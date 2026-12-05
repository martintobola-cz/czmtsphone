package cz.mts.phone.models

data class CallFilterResult(
    val ok: Boolean,
    val label: String,
    val status: String,
    val normalizedNumber: String,
    val iResultPositive : Int,
    val iResultNegative : Int,
    val iResultNeutral : Int,
    val source: String,
    val spamCheckSource: Int,
    val apiVersion: Int,
    val error: String? = null
)

