package cz.mts.callfilter

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

class MTsCallFilterProvider : ContentProvider() {

    companion object {
        private const val TAG = "CallFilterProvider"

        // Společný limit pro všechny tři zdroje dohromady (každý zdroj má navíc vlastních 3000 ms)
        private const val OVERALL_TIMEOUT_MS = 5_000L

        // call() běží na více binder threadech současně – zápis do SavedResults musí být atomický
        private val resultsLock = Any()
    }

    override fun onCreate(): Boolean = true

    private val allowedReporters = setOf("cz.mts.phone")

    private fun isReporterAllowed(): Boolean =
        Binder.getCallingUid() == Process.myUid() || callingPackage in allowedReporters

    private fun errorBundle(message: String): Bundle = Bundle().apply {
        putBoolean("ok", false)
        putString("error", message)
    }

    // Výjimka v jednom zdroji nesmí shodit celý provider; zdroj se prostě bere jako "bez výsledku".
    // CancellationException se musí propustit dál, jinak by se rozbilo rušení coroutine.
    private inline fun <T> safeCall(name: String, block: () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$name failed", e)
            null
        }

    // Čeká na výsledek nejdéle do společného deadline; při vypršení vrátí null (ostatní zdroje se tím neztratí).
    private suspend fun <T> Deferred<T>.awaitUntil(deadlineMs: Long): T? =
        withTimeoutOrNull((deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(1L)) { await() }

    private fun reportSpam(extras: Bundle?): Bundle {
        val out = Bundle()
        val ctx = context
        val number = extras?.getString("phone_number")

        val result = when {
            ctx == null ->            MTsCallfilterSpamReporter.Result(false, 0, 0, 0, "Context is null")
            !isReporterAllowed() ->   MTsCallfilterSpamReporter.Result(false, 0, 0, 0, "Caller not allowed")
            number.isNullOrBlank() -> MTsCallfilterSpamReporter.Result(false, 0, 0, 0, "Number null or blank!")
            else -> MTsCallfilterSpamReporter.report(
                ctx,
                number,
                extras.getString("subject") ?: "Other",
                extras.getBoolean("robocall", false),
                extras.getString("comment") ?: "",
                extras.getLong("violation_time_ms", 0L),
                extras.getString("consumer_state") ?: ""
            )
        }

        out.putBoolean("ok", result.ok)
        out.putInt("http_code", result.httpCode)
        out.putInt("inserted", result.inserted)
        out.putInt("failed", result.failed)
        out.putString("error", result.error)
        return out
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {

        if (context == null) return errorBundle("Context is null")
        if (!MTsCallfilterSettings.load(context!!).consent) return errorBundle("Run cz.mts.callfilter and agree the terms of use!")
        if (method == "report_spam") return reportSpam(extras)
        if (method != "lookup_number") return errorBundle("Unknown method: $method")

        var bOK = false
        var sErrorMuzutozvednout = ""
        var sErrorCallfilter = ""
        var sErrorPhoneblocknet = ""
        // Výsledky se skládají lokálně a do SavedResults se zapíšou najednou na konci
        // (prázdný řetězec = reset, stejně jako dřív na začátku).
        var sResultShouldianswer = ""
        var sResultCallfilterApp = ""
        var sResultPhoneBlock = ""
        var iResultNegative = 0
        var iResultPositive = 0
        var iResultNeutral = 0
        var sNumber = ""
        var sLabel = ""
        var sStatus = ""
        var spamCheckSource = 0

        val phoneNumber = extras?.getString("phone_number").orEmpty()
        val region = extras?.getString("region").orEmpty()
        val e164PhoneNumber = extras?.getString("e164_phone_number").orEmpty()

        if (phoneNumber.isNotBlank()) {

            val urlMuzutozvednout = "https://www.muzutozvednout.cz/search?q=" + formatForUrl(phoneNumber)
            val urlPhoneblocknet = "https://phoneblock.net/phoneblock/api/check"
            val urlCallFilter = "content://app.callfilter.api"

            val ctx = context
            if (ctx == null) {
                sErrorMuzutozvednout = "(0)Context is null"
            } else {
                // Zdroje povolené uživatelem (MainActivity → OK). Vypnuté zdroje se vůbec nevolají.
                val src = MTsCallfilterSettings.load(ctx)

                // null = zdroj je vypnutý, měl výjimku nebo vypršel společný timeout
                val resultMuzutozvednout: MTsCallfilterSimpleHttpFetcher.Result?
                val resultCallfilter: CallfilterAppResult?
                val phoneBlock: PhoneBlock.Result?

                // Vlastní scope: po timeoutu se úlohy zruší a provider nečeká na zamrzlý zdroj.
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                try {
                    val deadline = SystemClock.elapsedRealtime() + OVERALL_TIMEOUT_MS

                    val deferredMuzutozvednout = if (src.muzutozvednout) scope.async {
                        safeCall("muzutozvednout") { MTsCallfilterSimpleHttpFetcher.fetchSync(urlMuzutozvednout, 3000) }
                    } else null

                    val deferredCallfilter = if (src.callfilter) scope.async {
                        safeCall("callfilter") { getSpamCheckResultCallfilterApp(ctx, phoneNumber) }
                    } else null

                    val deferredPhoneblocknet = if (src.phoneBlock) scope.async {
                        safeCall("phoneblock") { PhoneBlock.lookup(urlPhoneblocknet, phoneNumber, e164PhoneNumber, src.phoneBlockToken, 3000,) }
                    } else null

                    // Každý zdroj se čeká zvlášť do společného deadline, takže už hotový výsledek
                    // se neztratí, když jiný zdroj vyprší.
                    val results = runBlocking {
                        Triple(
                            deferredMuzutozvednout?.awaitUntil(deadline),
                            deferredCallfilter?.awaitUntil(deadline),
                            deferredPhoneblocknet?.awaitUntil(deadline)
                        )
                    }
                    resultMuzutozvednout = results.first
                    resultCallfilter = results.second
                    phoneBlock = results.third
                } finally {
                    scope.cancel()
                }

                if (src.callfilter) {
                    if (resultCallfilter != null)
                    {
                        if (resultCallfilter.ok) {
                            sResultCallfilterApp = urlCallFilter + "\n" + resultCallfilter.toString()
                            bOK = true
                            iResultNegative += resultCallfilter.iResultNegative
                            iResultPositive += resultCallfilter.iResultPositive
                            iResultNeutral += resultCallfilter.iResultNeutral
                            sNumber = resultCallfilter.normalizedNumber
                            sLabel = resultCallfilter.label
                            if (resultCallfilter.status.lowercase() == "spam") {
                                sStatus = "spam"
                                spamCheckSource = 1
                            }
                        }
                        else {sErrorCallfilter = "(1)" + resultCallfilter.error }
                    } //if (result.success)
                    else {
                        sErrorCallfilter = "(1)no result - Callfilter.app not installed, request failed or timed out"
                    }
                    if (sErrorCallfilter.isNotBlank())
                        sResultCallfilterApp = urlCallFilter + "\n" + sErrorCallfilter
                }


                if (src.muzutozvednout) {
                    if (resultMuzutozvednout != null && resultMuzutozvednout.success)
                    {
                        val ratings = extractRatings(resultMuzutozvednout.html)
                        if (ratings != null) {
                            //result při úspěchu
                            sResultShouldianswer = urlMuzutozvednout + "\n" + ratings.toString()
                            bOK = true
                            iResultNegative += ratings.negative
                            iResultPositive += ratings.positive
                            iResultNeutral += ratings.neutral
                            sNumber = ratings.number
                            if ((spamCheckSource != 1) && (iResultNegative > (iResultPositive + iResultNeutral))) sStatus = "spam"
                               spamCheckSource = 2
                        }
                        else {sErrorMuzutozvednout = "(2)Parsing error!"}
                    } //if (result.success)
                    else {sErrorMuzutozvednout = "(2)" + (resultMuzutozvednout?.error ?: "Request failed or timed out")}
                    //result při erroru
                    if (sErrorMuzutozvednout.isNotBlank())
                        sResultShouldianswer = urlMuzutozvednout + "\n" + sErrorMuzutozvednout
                }


                if (src.phoneBlock) {
                    if (phoneBlock != null && phoneBlock.ok) {
                        sResultPhoneBlock = urlPhoneblocknet + "\n" + phoneBlock.toString()
                        bOK = true
                        if (phoneBlock.negative > 0 && phoneBlock.negative > iResultNegative && spamCheckSource != 1) {
                            sStatus = "spam"
                            spamCheckSource = 3
                        }
                        iResultNegative += phoneBlock.negative

                        if (sNumber.isEmpty()) sNumber = phoneBlock.normalizedNumber
                    } else {
                        sErrorPhoneblocknet = "(3)" + (phoneBlock?.error ?: "Request failed or timed out")
                    }
                    if (sErrorPhoneblocknet.isNotBlank())
                        sResultPhoneBlock = urlPhoneblocknet + "\n" + sErrorPhoneblocknet
                }

                if (!src.callfilter && !src.muzutozvednout && !src.phoneBlock)
                    sErrorMuzutozvednout = "(0)No source enabled"
            }

        // (!phoneNumber.isNullOrBlank())
        } else {sErrorMuzutozvednout = "(0)Number null or blank!"}

        // Zápis do sdílených výsledků najednou, aby se souběžná volání nepřepisovala po polovinách
        synchronized(resultsLock) {
            MTsCallfilterSavedResultsObject.sResultShouldianswer = sResultShouldianswer
            MTsCallfilterSavedResultsObject.sResultCallfilterApp = sResultCallfilterApp
            MTsCallfilterSavedResultsObject.sResultPhoneBlock = sResultPhoneBlock
        }

        return Bundle().apply {
            putBoolean("ok", bOK)
            putInt("negative_rating_count", iResultNegative)
            putInt("positive_rating_count", iResultPositive)
            putInt("neutral_rating_count", iResultNeutral)
            putString("normalized_number",sNumber)
            putString("error", sErrorCallfilter + sErrorMuzutozvednout + sErrorPhoneblocknet)
            putString("label", sLabel)
            putString("status", sStatus)
            putInt("spamCheckSource", spamCheckSource)
        }

    }


    // Nepotřebné metody – minimalisticky
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}