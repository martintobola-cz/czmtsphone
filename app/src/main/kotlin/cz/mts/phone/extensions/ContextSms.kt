package cz.mts.phone.extensions

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.Telephony.Mms
import android.provider.Telephony.MmsSms
import android.provider.Telephony.Sms
import android.provider.Telephony.Threads
import android.text.TextUtils
import androidx.core.net.toUri
import cz.mts.base.extensions.areDigitsOnly
import cz.mts.base.extensions.getBlockedNumbers
import cz.mts.base.extensions.getIntValue
import cz.mts.base.extensions.getIntValueOr
import cz.mts.base.extensions.getLongValue
import cz.mts.base.extensions.getStringValue
import cz.mts.base.extensions.queryCursor
import cz.mts.base.extensions.showErrorToast
import cz.mts.base.models.contacts.Contact
import cz.mts.phone.helpers.CacheContacts
import cz.mts.phone.helpers.SimCache
import cz.mts.phone.models.Conversation
import kotlin.text.contains
import kotlin.text.ifBlank
import kotlin.text.isEmpty
import kotlin.text.orEmpty
import kotlin.text.split
import kotlin.text.toInt

/**
 * Náhrada za 1375řádkový Context.kt - jen to, co je potřeba pro seznam konverzací
 * čtený přímo ze systémového SMS/MMS provideru (bez Room / DAO).
 * Nepoužívej spolu s původním Context.kt (duplicitní deklarace).
 */

// Koncepty jsou v původní aplikaci lokální Room tabulka, ne součást systému. Voláno z adaptéru.
fun Context.getAllDrafts(): HashMap<Long, String> = HashMap()

/**
 * Načte konverzace ze systému (content://mms-sms/conversations?simple=true). Vyžaduje READ_SMS.
 * Jména a fotky bere z [CacheContacts]; ten musí být před voláním načtený
 * (viz CacheContacts.getCachedContacts) a funkce se volá z vlákna na pozadí.
 */
fun Context.getConversations(
    threadId: Long? = null,
): ArrayList<Conversation> {
    val archiveAvailable = false

    val uri = "${Threads.CONTENT_URI}?simple=true".toUri()
    val projection = mutableListOf(
        Threads._ID,
        Threads.SNIPPET,
        Threads.DATE,
        Threads.READ,
        Threads.RECIPIENT_IDS,
    )

    if (archiveAvailable) {
        projection += Threads.ARCHIVED
    }

    var selection = "${Threads.MESSAGE_COUNT} > 0"
    var selectionArgs = arrayOf<String>()
    if (threadId != null) {
        selection += " AND ${Threads._ID} = ?"
        selectionArgs += threadId.toString()
    }

    val sortOrder = "${Threads.DATE} DESC"

    val conversations = ArrayList<Conversation>()
    val blockedNumbers = getBlockedNumbers()
    val unreadMap = getUnreadCountsByThread()
    // SIM se čte jen když jsou dostupné aspoň 2 SIM (jinak by ikona stejně nebyla vidět)
    val multipleSims = SimCache.areMultipleSIMsAvailable(this)
    try {
        queryCursorUnsafe(
            uri,
            projection.toTypedArray(),
            selection,
            selectionArgs,
            sortOrder
        ) { cursor ->
            val id = cursor.getLongValue(Threads._ID)
            var snippet = cursor.getStringValue(Threads.SNIPPET) ?: ""
            if (snippet.isEmpty()) {
                snippet = getThreadSnippet(id)
            }

            var date = cursor.getLongValue(Threads.DATE)
            if (date.toString().length > 10) {
                date /= 1000
            }

            val rawIds = cursor.getStringValue(Threads.RECIPIENT_IDS)
            val recipientIds =
                rawIds.split(" ").filter { it.areDigitsOnly() }.map { it.toInt() }.toMutableList()
            val phoneNumbers = getThreadPhoneNumbers(recipientIds)
            if (phoneNumbers.isEmpty())// || phoneNumbers.any { isNumberBlocked(it, blockedNumbers)})
               return@queryCursorUnsafe


            val contacts = phoneNumbers.map { CacheContacts.findContactByPhoneNumber(it) }
            val names = phoneNumbers.mapIndexed { i, number -> contacts[i].displayNameOr(number) }
            val title = TextUtils.join(", ", names)
            val photoUri =
                if (phoneNumbers.size == 1) contacts.first()?.photoUri.orEmpty() else ""
            val isGroupConversation = phoneNumbers.size > 1
            val read = cursor.getIntValue(Threads.READ) == 1
            val archived =
                if (archiveAvailable) cursor.getIntValue(Threads.ARCHIVED) == 1 else false
            val unreadCount = if (!read) unreadMap[id] ?: 0 else 0
            val conversation = Conversation(
                threadId = id,
                snippet = snippet,
                date = date.toInt(),
                read = read,
                title = title,
                photoUri = photoUri,
                isGroupConversation = isGroupConversation,
                phoneNumber = phoneNumbers.first(),
                isArchived = archived,
                unreadCount = unreadCount,
            )
            // dotazy do provideru jen pro vlákna, která jsme ještě neviděli nebo se změnila
            conversation.subscriptionId = if (multipleSims) {
                SimCache.getThreadSubscriptionId(id, conversation.date) { getLastSubscriptionId(id) }
            } else {
                -1
            }
            conversations.add(conversation)
        }
    } catch (sqliteException: SQLiteException) {
        if (
            sqliteException.message?.contains("no such column: archived") == true
            && archiveAvailable
        ) {
            //config.isArchiveAvailable = false
            return getConversations(threadId)
        } else {
            showErrorToast(sqliteException)
        }
    } catch (e: Exception) {
        showErrorToast(e)
    }

    conversations.sortByDescending { it.date }
    return conversations
}

/**
 * Subscription ID SIM, přes kterou šla poslední zpráva vlákna (SMS i MMS, vyhrává novější).
 * Vrací -1, když se nepodaří zjistit. Dva dotazy s LIMIT 1 na vlákno.
 */
fun Context.getLastSubscriptionId(threadId: Long): Int {
    val args = arrayOf(threadId.toString())
    var lastDateMs = -1L
    var subscriptionId = -1

    queryCursor(
        Sms.CONTENT_URI,
        arrayOf(Sms.DATE, Sms.SUBSCRIPTION_ID),
        "${Sms.THREAD_ID} = ?",
        args,
        "${Sms.DATE} DESC LIMIT 1",
        showErrors = false
    ) { cursor ->
        lastDateMs = cursor.getLongValue(Sms.DATE)
        subscriptionId = cursor.getIntValueOr(key = Sms.SUBSCRIPTION_ID, defaultValue = -1)
    }

    // datum v tabulce MMS je v sekundách (u SMS v ms)
    queryCursor(
        Mms.CONTENT_URI,
        arrayOf(Mms.DATE, Mms.SUBSCRIPTION_ID),
        "${Mms.THREAD_ID} = ?",
        args,
        "${Mms.DATE} DESC LIMIT 1",
        showErrors = false
    ) { cursor ->
        val mmsDateMs = cursor.getLongValue(Mms.DATE) * 1000
        if (mmsDateMs > lastDateMs) {
            lastDateMs = mmsDateMs
            subscriptionId = cursor.getIntValueOr(key = Mms.SUBSCRIPTION_ID, defaultValue = -1)
        }
    }

    return subscriptionId
}

fun Context.getUnreadCountsByThread(): Map<Long, Int> {
    val result = HashMap<Long, Int>(128)

    fun bump(id: Long) {
        result[id] = (result[id] ?: 0) + 1
    }

    // Unread SMS
    queryCursor(
        uri = Sms.CONTENT_URI,
        projection = arrayOf(Sms.THREAD_ID),
        selection = "${Sms.READ}=0 AND ${Sms.TYPE}=${Sms.MESSAGE_TYPE_INBOX}",
        selectionArgs = null,
        showErrors = false
    ) { bump(it.getLongValue(Sms.THREAD_ID)) }

    // Unread MMS
    queryCursor(
        uri = Mms.CONTENT_URI,
        projection = arrayOf(Mms.THREAD_ID),
        selection = "${Mms.READ}=0 AND ${Mms.MESSAGE_BOX}=${Mms.MESSAGE_BOX_INBOX}",
        selectionArgs = null,
        showErrors = false
    ) { bump(it.getLongValue(Mms.THREAD_ID)) }

    return result
}

/**
 * Záložní snippet, když ho Threads tabulka nemá. Zjednodušeno oproti originálu:
 * bere jen poslední SMS (originál navíc skládá text z MMS přes getMMS()).
 */
fun Context.getThreadSnippet(threadId: Long): String {
    var snippet = ""
    try {
        val cursor = contentResolver.query(
            Sms.CONTENT_URI,
            arrayOf(Sms.BODY),
            "${Sms.THREAD_ID} = ?",
            arrayOf(threadId.toString()),
            "${Sms.DATE} DESC LIMIT 1"
        )
        cursor?.use {
            if (it.moveToFirst()) {
                snippet = it.getStringValue(Sms.BODY)
            }
        }
    } catch (_: Exception) {
    }
    return snippet
}

fun Context.getThreadPhoneNumbers(recipientIds: List<Int>): ArrayList<String> {
    val numbers = ArrayList<String>()
    recipientIds.forEach {
        numbers.add(getPhoneNumberFromAddressId(it))
    }
    return numbers
}

/**
 * TODO: ověř názvy členů tvého [Contact]. Předpokládám Fossify variantu
 * (getNameToDisplay(), photoUri: String). Změň jen tady.
 */
internal fun Contact?.displayNameOr(fallback: String): String {
    val name = this?.getNameToDisplay().orEmpty()
    return name.ifBlank { fallback }
}

fun Context.getPhoneNumberFromAddressId(canonicalAddressId: Int): String {
    val uri = Uri.withAppendedPath(MmsSms.CONTENT_URI, "canonical-addresses")
    val projection = arrayOf(Mms.Addr.ADDRESS)
    val selection = "${Mms._ID} = ?"
    val selectionArgs = arrayOf(canonicalAddressId.toString())
    try {
        val cursor = contentResolver.query(uri, projection, selection, selectionArgs, null)
        cursor?.use {
            if (it.moveToFirst()) {
                return it.getStringValue(Mms.Addr.ADDRESS)
            }
        }
    } catch (e: Exception) {
        showErrorToast(e)
    }
    return ""
}

private fun Context.queryCursorUnsafe(
    uri: Uri,
    projection: Array<String>,
    selection: String? = null,
    selectionArgs: Array<String>? = null,
    sortOrder: String? = null,
    callback: (cursor: Cursor) -> Unit,
) {
    val cursor = contentResolver.query(uri, projection, selection, selectionArgs, sortOrder)
    cursor?.use {
        if (cursor.moveToFirst()) {
            do {
                callback(cursor)
            } while (cursor.moveToNext())
        }
    }
}

//fun Context.subscriptionManagerCompat(): SubscriptionManager {
//    return getSystemService(SubscriptionManager::class.java)
//}

/**
 * Označí všechny přijaté SMS a MMS ve vlákně jako přečtené (a viděné) v systémovém provideru.
 * Pozor: zápis do SMS providera smí od Androidu 4.4 jen výchozí SMS aplikace. Ostatní aplikace
 * buď dostanou SecurityException, nebo se update tiše ignoruje - proto je vše v try/catch.
 * Volej z vlákna na pozadí.
 */
fun Context.markThreadMessagesRead(threadId: Long) {
    val id = threadId.toString()
    try {
        val smsValues = ContentValues().apply {
            put(Sms.READ, 1)
            put(Sms.SEEN, 1)
        }
        val smsSelection =
            "${Sms.THREAD_ID}=? AND ${Sms.TYPE}=? AND (${Sms.READ}=? OR ${Sms.SEEN}=?)"
        val smsArgs = arrayOf(id, Sms.MESSAGE_TYPE_INBOX.toString(), "0", "0")
        contentResolver.update(Sms.CONTENT_URI, smsValues, smsSelection, smsArgs)

        val mmsValues = ContentValues().apply {
            put(Mms.READ, 1)
            put(Mms.SEEN, 1)
        }
        val mmsSelection =
            "${Mms.THREAD_ID}=? AND ${Mms.MESSAGE_BOX}=? AND (${Mms.READ}=? OR ${Mms.SEEN}=?)"
        val mmsArgs = arrayOf(id, Mms.MESSAGE_BOX_INBOX.toString(), "0", "0")
        contentResolver.update(Mms.CONTENT_URI, mmsValues, mmsSelection, mmsArgs)
    } catch (_: SecurityException) {
        // aplikace není výchozí SMS aplikace
    } catch (_: Exception) {
    }
}
