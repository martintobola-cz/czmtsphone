package cz.mts.phone.models

data class SpamReportResult(
    val ok: Boolean,
    val httpCode: Int,
    val inserted: Int,
    val failed: Int,
    val error: String,
    val alreadyReported: Boolean = false   // true = číslo už bylo dříve nahlášeno, na server se nic neposílalo
)