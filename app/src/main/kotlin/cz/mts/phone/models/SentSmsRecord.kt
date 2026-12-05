package cz.mts.phone.models

data class SentSmsRecord(
    val phoneNumber: String,
    val message: String,
    val timestamp: Long = System.currentTimeMillis()
)