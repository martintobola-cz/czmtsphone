package cz.mts.callfilter

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.HttpsURLConnection

object PhoneBlock {
    private val retryAfter = AtomicLong(0L)

    private val RATING_TO_LABEL = mapOf(
        "A_LEGITIMATE" to "business",
        "B_MISSED" to "silent_call",
        "C_PING" to "silent_call",
        "D_POLL" to "surveys",
        "E_ADVERTISING" to "telemarketing",
        "F_GAMBLE" to "financial_services",
        "G_FRAUD" to "scam"
    )

    private val NEGATIVE_RATINGS = setOf(
        "B_MISSED", "C_PING", "D_POLL", "E_ADVERTISING", "F_GAMBLE", "G_FRAUD"
    )

    data class Result(
        val ok: Boolean = false,
        val enabled: Boolean = true,
        val normalizedNumber: String = "",
        val rating: String = "",
        val votes: Int = 0,
        val votesWildcard: Int = 0,
        val archived: Boolean = false,
        val whiteListed: Boolean = false,
        val blackListed: Boolean = false,
        val label: String = "",
        val error: String = ""
    ) {
        // Do not treat range votes as reports of this exact number.
        val negative: Int get() = if (ok && !archived && !whiteListed &&
            rating in NEGATIVE_RATINGS) votes else 0
    }

    fun lookup(apiUrl: String, rawNumber: String, e164PhoneNumber: String, token: String, iTimeout: Int): Result {
        if (token.isBlank()) return Result(enabled = false, error = "empty token")
        if (e164PhoneNumber.isBlank()) return Result(error = "invalid e164PhoneNumber")
        if (android.os.SystemClock.elapsedRealtime() < retryAfter.get())
            return Result(error = "Rate limited - retry later")
        return try {
            val url = "$apiUrl?sha1=${sha1(e164PhoneNumber)}&prefix10=${sha1(e164PhoneNumber.dropLast(1))}" +
                    "&prefix100=${sha1(e164PhoneNumber.dropLast(2))}&format=json"
            val conn = URL(url).openConnection() as HttpsURLConnection
            try {
                conn.requestMethod = "GET"
                conn.connectTimeout = iTimeout
                conn.readTimeout = iTimeout
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Authorization", "Bearer $token")
                conn.setRequestProperty("Accept", "application/json")
                conn.setRequestProperty("User-Agent", "Mozzila Linux")
                val code = conn.responseCode
                if (code == 429) {
                    val seconds = (conn.getHeaderField("Retry-After")?.toLongOrNull() ?: 60L).coerceIn(60L, 86400L)
                    retryAfter.set(android.os.SystemClock.elapsedRealtime() + seconds * 1000)
                }
                if (code != 200) return Result(error = "HTTP $code" + if (code == 401) " - check token" else "")
                val json = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                if (!json.has("votes") || !json.has("rating")) return Result(error = "Invalid PhoneBlock response")

                val rating = json.optString("rating")
                val votes = json.optInt("votes").coerceAtLeast(0)
                val archived = json.optBoolean("archived")
                val blackListed = json.optBoolean("blackListed")

                Result(
                    ok = true,
                    normalizedNumber = e164PhoneNumber,
                    rating = rating,
                    votes = votes,
                    votesWildcard = json.optInt("votesWildcard").coerceAtLeast(0),
                    archived = archived,
                    whiteListed = json.optBoolean("whiteListed"),
                    blackListed = blackListed,
                    label = if (archived) "" else pickLabel(json, rating, votes, blackListed)
                )
            } finally { conn.disconnect() }
        } catch (e: Exception) {
            Result(error = e.javaClass.simpleName)
        }
    }

    /** Vrátí jedinou kategorii s nejvíce hlasy, případně "" když žádná není. */
    private fun pickLabel(json: JSONObject, rating: String, votes: Int, blackListed: Boolean): String {
        if (blackListed) return "personal_blacklist"

        val perLabel = LinkedHashMap<String, Int>()

        fun add(r: String, v: Int) {
            val l = RATING_TO_LABEL[r] ?: return
            if (v > 0) perLabel[l] = (perLabel[l] ?: 0) + v
        }

        when (val r = json.opt("ratings")) {
            is JSONObject -> r.keys().forEach { add(it, r.optInt(it)) }
            is JSONArray -> for (i in 0 until r.length()) {
                r.optJSONObject(i)?.let {
                    add(it.optString("rating"), it.optInt("votes"))
                }
            }
        }

        if (perLabel.isEmpty()) add(rating, votes)

        return perLabel.maxByOrNull { it.value }?.key ?: ""
    }

    private fun sha1(value: String): String = MessageDigest.getInstance("SHA-1")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02X".format(Locale.ROOT, it.toInt() and 0xff) }
}