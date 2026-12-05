package cz.mts.callfilter

import android.content.Context
import android.net.Uri
import android.os.Bundle


data class CallfilterAppResult(
    val ok: Boolean,
    val label: String,
    val status: String,
    val normalizedNumber: String,
    val iResultPositive : Int,
    val iResultNegative : Int,
    val iResultNeutral : Int,
    val source: String,
    val apiVersion: Int,
    val error: String? = null
)

fun getSpamCheckResultCallfilterApp(
    context: Context,
    phoneNumber: String
): CallfilterAppResult? {
    return try {
        val bundle = context.contentResolver.call(
            Uri.parse("content://app.callfilter.api"),
            "lookup_number",
            null,
            Bundle().apply { putString("phone_number", phoneNumber) }
        )

        bundle?.let {
            CallfilterAppResult(
                ok = it.getBoolean("ok"),
                label = it.getString("label").orEmpty(),
                status = it.getString("status").orEmpty(),
                normalizedNumber = it.getString("normalized_number").orEmpty(),
                iResultPositive = it.getInt("positive_rating_count", 0),
                iResultNegative = it.getInt("negative_rating_count", 0),
                iResultNeutral = it.getInt("neutral_rating_count", 0),
                source = it.getString("source").orEmpty(),
                apiVersion = it.getInt("api_version", 0),
                error = it.getString("error")
            )
        }

    } catch (e: Exception) {
        null
    }
}


