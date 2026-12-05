package cz.mts.phone.models

// a simpler Contact model containing just info needed at the call screen
data class ContactMinimal(
        val id: Long,
        val name: String,
        val photoUri: String?
    )

