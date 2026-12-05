package cz.mts.phone.activities

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import cz.mts.phone.R
import cz.mts.phone.dialogs.QuickSmsDialog
import cz.mts.phone.helpers.SmsHistoryManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

class QuickSmsActivity : SimpleActivity() {

    // BaseSimpleActivity volá setTheme() s vlastním tématem, takže ho vždy nahradíme průhledným.
    override fun setTheme(resId: Int) {
        super.setTheme(R.style.Theme_Transparent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val number = intent.getStringExtra(EXTRA_NUMBER).orEmpty()
        val message = intent.getStringExtra(EXTRA_MESSAGE).orEmpty()
        // Po obnovení aktivity (např. po zabití procesu) se neposílá znovu.
        if (savedInstanceState != null || number.isBlank() || message.isBlank()) {
            finish()
            return
        }
        val subId = intent.getIntExtra(EXTRA_SUB_ID, SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        val delayMs = intent.getLongExtra(EXTRA_DELAY_MS, DEFAULT_DELAY_MS)

        val dialog = QuickSmsDialog(this, number, message) { finish() }

        lifecycleScope.launch {
            // null = odesláno, jinak text chyby
            var error: String?
            try {
                // 1) pauza před odesláním (dialog ukazuje "Odesílám...")
                delay(delayMs)

                // 2) odeslání + odpočet do timeoutu
                val deadline = SystemClock.elapsedRealtime() + RESULT_TIMEOUT_MS
                val ticker = launch {
                    while (isActive) {
                        val left = deadline - SystemClock.elapsedRealtime()
                        dialog.showWaiting(secondsLeft(left))
                        delay(200L)
                    }
                }
                try {
                    error = sendAndAwait(number, subId, message)?.let { failed(errorReason(it)) }
                } finally {
                    ticker.cancel()
                }
            } catch (e: TimeoutCancellationException) {
                error = failed(getString(R.string.quick_sms_error_timeout, (RESULT_TIMEOUT_MS / 1000).toInt()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // SecurityException (chybí SEND_SMS), IllegalArgumentException apod.
                error = failed(e.message ?: e.javaClass.simpleName)
            }

            if (error == null) {
                runCatching {
                    withContext(Dispatchers.IO) {
                        SmsHistoryManager.saveSms(
                            context = applicationContext,
                            phoneNumber = number,
                            message = message
                        )
                    }
                }
                dialog.showSuccess()
                delay(SUCCESS_CLOSE_DELAY_MS)
                dialog.dismiss()
                finish()
            } else {
                dialog.showError(error)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // BaseSimpleActivity tady nastavila neprůhlednou barvu pozadí okna
        window.decorView.setBackgroundColor(Color.TRANSPARENT)
    }

    private fun secondsLeft(ms: Long) = ((ms.coerceAtLeast(0) + 999) / 1000).toInt()

    private fun failed(reason: String) = getString(R.string.quick_sms_failed, reason)

    private fun errorReason(code: Int) = when (code) {
        SmsManager.RESULT_ERROR_NO_SERVICE -> getString(R.string.quick_sms_error_no_service)
        SmsManager.RESULT_ERROR_RADIO_OFF -> getString(R.string.quick_sms_error_radio_off)
        SmsManager.RESULT_ERROR_NULL_PDU -> getString(R.string.quick_sms_error_null_pdu)
        SmsManager.RESULT_ERROR_GENERIC_FAILURE -> getString(R.string.quick_sms_error_generic)
        else -> getString(R.string.quick_sms_error_code, code)
    }

    // ---------------------------------------------------------------- SMS

    /** @return null při úspěchu, jinak první chybový kód z `sentIntent`. */
    private suspend fun sendAndAwait(number: String, subId: Int, message: String): Int? {
        val app = applicationContext
        val action = "$ACTION_SENT.${UUID.randomUUID()}"
        val result = CompletableDeferred<Int?>()

        val sms = smsManagerFor(app, subId)
        val parts = sms.divideMessage(message)
        var remaining = parts.size
        var firstError: Int? = null

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (resultCode != Activity.RESULT_OK && firstError == null) firstError = resultCode
                if (--remaining > 0) return
                result.complete(firstError)
            }
        }

        ContextCompat.registerReceiver(
            app, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        try {
            val sentPi = PendingIntent.getBroadcast(
                app, 0,
                Intent(action).setPackage(app.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            if (parts.size == 1) {
                sms.sendTextMessage(number, null, message, sentPi, null)
            } else {
                val sentList = ArrayList<PendingIntent>(List(parts.size) { sentPi })
                sms.sendMultipartTextMessage(number, null, parts, sentList, null)
            }
            return withTimeout(RESULT_TIMEOUT_MS) { result.await() }
        } finally {
            try { app.unregisterReceiver(receiver) } catch (_: Exception) {}
        }
    }

    private fun smsManagerFor(ctx: Context, subId: Int): SmsManager {
        val hasSub = subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val base = ctx.getSystemService(SmsManager::class.java)
            if (hasSub) base.createForSubscriptionId(subId) else base
        } else {
            @Suppress("DEPRECATION")
            if (hasSub) SmsManager.getSmsManagerForSubscriptionId(subId)
            else SmsManager.getDefault()
        }
    }

    companion object {
        private const val ACTION_SENT = "cz.mts.phone.QUICK_SMS_SENT"
        private const val EXTRA_NUMBER = "extra_number"
        private const val EXTRA_MESSAGE = "extra_message"
        private const val EXTRA_SUB_ID = "extra_sub_id"
        private const val EXTRA_DELAY_MS = "extra_delay_ms"
        private const val DEFAULT_DELAY_MS = 2_000L
        private const val RESULT_TIMEOUT_MS = 20_000L
        private const val SUCCESS_CLOSE_DELAY_MS = 1_000L

        /** Volat z CallActivity, dokud je ještě viditelná. */
        fun start(
            context: Context,
            phoneNumber: String,
            subscriptionId: Int,
            message: String,
            delayMs: Long = DEFAULT_DELAY_MS
        ) {
            if (phoneNumber.isBlank() || message.isBlank()) return
            val intent = Intent(context, QuickSmsActivity::class.java).apply {
                putExtra(EXTRA_NUMBER, phoneNumber)
                putExtra(EXTRA_MESSAGE, message)
                putExtra(EXTRA_SUB_ID, subscriptionId)
                putExtra(EXTRA_DELAY_MS, delayMs)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
