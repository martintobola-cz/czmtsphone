package cz.mts.phone.dialogs

import android.graphics.Color
import android.view.LayoutInflater
import android.widget.Button
import androidx.appcompat.app.AlertDialog
import cz.mts.base.activities.BaseSimpleActivity
import cz.mts.base.extensions.getAlertDialogBuilder
import cz.mts.base.extensions.getProperTextColor
import cz.mts.base.extensions.setupDialogStuff
import cz.mts.base.views.MyTextView
import cz.mts.phone.R

/**
 * Dialog pro odesílání rychlé SMS:
 *
 *   **číslo**                          [✅ / ⚠️]
 *   text zprávy
 *
 *   stav (Odesílám… / Čekám na výsledek… 20 s / text chyby)
 *
 * Během odesílání jde dialog zavřít jen programově (OK je vidět, ale neaktivní,
 * zpět ani klepnutí bokem nefunguje). Po [showError] se OK aktivuje a dialog jde
 * zavřít i klepnutím bokem. [onDismissed] se volá při každém zavření dialogu.
 * Vzhled (pozadí, barvy, tlačítka) řeší setupDialogStuff.
 */
class QuickSmsDialog(
    private val activity: BaseSimpleActivity,
    number: String,
    message: String,
    private val onDismissed: () -> Unit
) {
    private val view = LayoutInflater.from(activity).inflate(R.layout.dialog_quick_sms, null)
    private val resultView = view.findViewById<MyTextView>(R.id.quickSmsResult)
    private val statusView = view.findViewById<MyTextView>(R.id.quickSmsStatus)
    private var dialog: AlertDialog? = null

    init {
        val numberView = view.findViewById<MyTextView>(R.id.quickSmsNumber)
        val messageView = view.findViewById<MyTextView>(R.id.quickSmsMessage)

        // Barva textu aplikace; průhlednost stavového řádku (0.7) je v XML.
        val textColor = activity.getProperTextColor()
        listOf(numberView, messageView, resultView, statusView).forEach { it.setTextColor(textColor) }

        numberView.text = number
        messageView.text = "📨 " + message
        statusView.text = activity.getString(R.string.quick_sms_sending)

        val builder = activity.getAlertDialogBuilder()
            .setPositiveButton(R.string.ok, null) // klepnutí = dismiss -> onDismissed
            .setCancelable(false)                 // během odesílání nejde zrušit ani zpět
            .setOnDismissListener { onDismissed() }

        // Bez titulku, bez zavření klepnutím bokem (to se povolí až po chybě).
        activity.setupDialogStuff(view, builder, cancelOnTouchOutside = false) { alertDialog ->
            dialog = alertDialog
            okButton()?.apply {
                isEnabled = false
                alpha = 0.4f
            }
        }
    }

    /** Odpočet do timeoutu: "Čekám na výsledek… 20 s". */
    fun showWaiting(secondsLeft: Int) {
        statusView.text = activity.getString(R.string.quick_sms_waiting, secondsLeft)
    }

    /** Úspěch: ✅ vpravo na prvním řádku. Zavření řeší volající (po krátké pauze). */
    fun showSuccess() {
        resultView.text = activity.getString(R.string.quick_sms_emoji_ok)
        statusView.text = activity.getString(R.string.quick_sms_sent)
    }

    /** Chyba: ⚠️, červený text chyby, aktivní OK a zavření klepnutím bokem. */
    fun showError(text: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        val d = dialog ?: return

        resultView.text = activity.getString(R.string.quick_sms_emoji_error)
        statusView.apply {
            this.text = text
            setTextColor(Color.RED)
            alpha = 1f
        }

        d.setCancelable(true)
        d.setCanceledOnTouchOutside(true)
        okButton()?.apply {
            isEnabled = true
            alpha = 1f
        }
    }

    fun dismiss() {
        dialog?.dismiss()
    }

    private fun okButton(): Button? = dialog?.getButton(AlertDialog.BUTTON_POSITIVE)
}
