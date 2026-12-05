package cz.mts.phone.models

import java.time.Instant
import java.time.ZoneId

/**
 * Položka seznamu SMS konverzací: datumová hlavička nebo samotná konverzace.
 * Obdoba [CallLogItem] u recent calls (Conversation je Room entita, proto je jen obalená).
 */
sealed class ConversationListItem {

    data class Header(
        val timestamp: Long,   // ms
        val dayCode: String,
    ) : ConversationListItem()

    data class Entry(
        val conversation: Conversation,
    ) : ConversationListItem()

    /** Stabilní ID pro RecyclerView. Hlavičky mají záporné ID (podle dne), konverzace threadId. */
    fun stableId(): Long = when (this) {
        is Header -> {
            val epochDay = Instant.ofEpochMilli(timestamp)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
                .toEpochDay()
            -(epochDay + 1)
        }

        is Entry -> conversation.threadId
    }
}
