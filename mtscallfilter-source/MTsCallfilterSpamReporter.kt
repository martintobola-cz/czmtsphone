package cz.mts.callfilter

import android.content.Context
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.HttpsURLConnection

/**
 * Odeslání hlášení spamu na https://api.callfilter.app/upload/post
 * Vždy se posílá JSON pole s jedním objektem (hlásí se jedno číslo najednou).
 */
object MTsCallfilterSpamReporter {

    private const val ENDPOINT = "https://api.callfilter.app/upload/post"
    private const val DUPLICATE_WINDOW_MS = 10 * 60 * 1000L

    // API nezaručuje deduplikaci, proto si posledně hlášená čísla hlídáme sami
    private val recent = HashMap<String, Long>()

    data class Result(
        val ok: Boolean,
        val httpCode: Int,
        val inserted: Int,
        val failed: Int,
        val error: String
    )

    /**
     * Blokující volání – spouštět mimo hlavní vlákno (ContentProvider.call je v pořádku).
     */
    fun report(
        context: Context,
        rawNumber: String,
        subject: String = "Other",
        robocall: Boolean = false,
        comment: String = "",
        violationTimeMs: Long = 0L,      // čas hovoru (epoch ms); 0 = použije se aktuální čas
        consumerState: String = ""       // region/stát, např. "Moravian-Silesian Region"
    ): Result {
        val apiKey = BuildConfig.CALLFILTER_API_KEY
        if (apiKey.isBlank()) return fail("API key is missing (callfilter.apiKey in local.properties)")

        val number = rawNumber //toE164(context, rawNumber)
            //?: return fail("Number is not in international format")

        // Ochrana proti dvojitému odeslání téhož čísla
        synchronized(recent) {
            val now = System.currentTimeMillis()
            recent.entries.removeAll { now - it.value > DUPLICATE_WINDOW_MS }
            if (recent.containsKey(number)) return fail("Number was already reported recently")
            recent[number] = now
        }

        var outcomeUnknown = false
        val result: Result = try {
            send(number, subject, robocall, comment, violationTimeMs, consumerState, apiKey)
        } catch (e: SocketTimeoutException) {
            outcomeUnknown = true   // nevíme, jestli se záznam uložil – nemazat rezervaci
            fail("Timeout - delivery outcome unknown")
        } catch (e: Exception) {
            fail(e.message ?: "Network error")
        }

        // 5xx = výsledek nejistý, rezervaci necháme. Jinak (síťová chyba, 4xx) povolíme další pokus.
        if (!result.ok && !outcomeUnknown && result.httpCode !in 500..599) {
            synchronized(recent) { recent.remove(number) }
        }
        return result
    }

    private fun send(
        number: String,
        subject: String,
        robocall: Boolean,
        comment: String,
        violationTimeMs: Long,
        consumerState: String,
        apiKey: String
    ): Result {
        val nowMs = System.currentTimeMillis()
        val created = isoFromMillis(nowMs)
        // čas hovoru: neplatný nebo budoucí čas nahradíme aktuálním
        val violation = isoFromMillis(if (violationTimeMs in 1..nowMs) violationTimeMs else nowMs)
        val subj = if (subject == "Telemarketing") "Telemarketing" else "Other" // jen známé hodnoty

        val payload = JSONArray().put(
            JSONObject().apply {
                put("PhoneNumber", number)
                put("CreatedDate", created)
                put("ViolationDate", violation)
                put("ConsumerState", consumerState.trim().take(100))
                put("Subject", subj)
                put("RecordedMessageOrRobocall", if (robocall) "Y" else "N")
                put("Comment", comment.take(200))
            }
        ).toString()

        val body = payload.toByteArray(Charsets.UTF_8)
        val conn = URL(ENDPOINT).openConnection() as HttpsURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setRequestProperty("x-auth", apiKey)
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""

            val json = try { JSONObject(text) } catch (e: Exception) { null }
            val status = json?.optString("status").orEmpty()
            val inserted = json?.optInt("inserted", -1) ?: -1
            val failed = json?.optInt("failed", -1) ?: -1
            val error = json?.optString("errors").orEmpty()

            val ok = ((code == 200 && status == "success") || (code == 201 && status == "ok")) && failed == 0 && inserted == 1
            return Result(ok, code, inserted, failed, error)
        } finally {
            conn.disconnect()
        }
    }

    private fun fail(msg: String) = Result(false, 0, 0, 0, msg)

    private fun isoFromMillis(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(ms))

}
