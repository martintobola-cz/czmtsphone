package cz.mts.phone.models

data class RecordedFile(
    val path: String,
    val name: String,
    val size: Long,
    val modified: Long,
    val durationMs: Long = 0L
)

