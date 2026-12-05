package cz.mts.phone.models

data class RatingResult(
    val text: String,
    val isSpam: Boolean, //TRUE pouze pokud je detekce na spam pozitivní
    val spamCheckSource: Int //odkud pochází spam hodnocení
)
