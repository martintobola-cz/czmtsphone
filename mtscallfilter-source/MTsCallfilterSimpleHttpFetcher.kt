package cz.mts.callfilter

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URL
import javax.net.ssl.HttpsURLConnection

object MTsCallfilterSimpleHttpFetcher {

    data class Result(
        val success: Boolean,
        val html: String,
        val error: String
    )

    fun fetchSync(url: String, iTimeout: Int): Result {
        return try {
            val html = download(url, iTimeout)
            Result(success = html.success, html = html.html, error = html.error)
        } catch (e: Exception) {
            Result(success = false, html = "", error = e.message ?: ("Error get$url"))
        }
    }

    private fun download(urlString: String, iTimeout: Int): Result {
        val url = URL(urlString)
        val connection = url.openConnection() as HttpsURLConnection

        connection.requestMethod = "GET"
        connection.connectTimeout = iTimeout
        connection.readTimeout = iTimeout

        var sHtml = ""
        var sError = ""

        try {
            val reader = BufferedReader(InputStreamReader(connection.inputStream))
            sHtml = reader.readText()
            reader.close()
        } catch (e: Exception) {
            sError = e.message ?: ("Error get$urlString")
        } finally {
            connection.disconnect()
        }

        return Result(sError.isBlank(), sHtml, sError)
    }
}