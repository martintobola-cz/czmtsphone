package cz.mts.phone.extensions

import android.content.Context
import android.net.Uri
import android.provider.Telephony.Mms
import android.provider.Telephony.MmsSms
import android.provider.Telephony.Sms
import android.provider.Telephony.ThreadsColumns
import android.telephony.SubscriptionManager
import androidx.core.net.toUri
import cz.mts.base.extensions.areDigitsOnly
import cz.mts.base.extensions.getBlockedNumbers
import cz.mts.base.extensions.getIntValue
import cz.mts.base.extensions.getIntValueOr
import cz.mts.base.extensions.getLongValue
import cz.mts.base.extensions.getStringValue
import cz.mts.base.extensions.queryCursor
import cz.mts.base.helpers.MAX_MESSAGE_LENGTH
import cz.mts.base.helpers.MESSAGES_LIMIT
import cz.mts.base.helpers.isQPlus
import cz.mts.base.models.PhoneNumber
import cz.mts.base.models.SimpleContact
import cz.mts.phone.helpers.CacheContacts
import cz.mts.phone.models.Attachment
import cz.mts.phone.models.Message
import cz.mts.phone.models.MessageAttachment
import cz.mts.phone.models.NamePhoto
import kotlin.text.orEmpty
import kotlin.text.split
import kotlin.text.take
import kotlin.text.toInt

/**
 * Čtení zpráv jednoho vlákna přímo ze systémového SMS/MMS provideru (bez Room).
 * Jména a fotky jdou z CacheContacts. Nahrazuje v Context.kt tyto funkce:
 * getMessages, getMMS, getMMSSender, getMmsAttachment, getThreadParticipants,
 * getThreadRecipientIds a getNameAndPhotoFromPhoneNumber.
 * Funkce volej z vlákna na pozadí a až po načtení CacheContacts.
 */

private const val ADDRESS_SEPARATOR = "|"

// PduHeaders.FROM z knihovny android-smsmms (aby ji tenhle soubor nepotřeboval)
private const val PDU_HEADER_FROM = 137

fun Context.getNameAndPhotoFromPhoneNumber(number: String): NamePhoto {
    val contact = CacheContacts.findContactByPhoneNumber(number)
    return NamePhoto(contact.displayNameOr(number), contact?.photoUri)
}

fun Context.getMessages(
    threadId: Long,
    dateFrom: Int = -1,
    limit: Int = MESSAGES_LIMIT,
): ArrayList<Message> {
    val projection = arrayOf(
        Sms._ID,
        Sms.BODY,
        Sms.TYPE,
        Sms.ADDRESS,
        Sms.DATE,
        Sms.READ,
        Sms.THREAD_ID,
        Sms.SUBSCRIPTION_ID,
        Sms.STATUS
    )

    val rangeQuery = if (dateFrom == -1) "" else "AND ${Sms.DATE} < ${dateFrom.toLong() * 1000}"
    val selection = "${Sms.THREAD_ID} = ? $rangeQuery"
    val selectionArgs = arrayOf(threadId.toString())
    val sortOrder = "${Sms.DATE} DESC LIMIT $limit"

    val blockStatus = HashMap<String, Boolean>()
    val blockedNumbers = getBlockedNumbers()
    val result = ArrayList<Message>()
    queryCursor(
        Sms.CONTENT_URI, projection, selection, selectionArgs, sortOrder, showErrors = true
    ) { cursor ->
        val senderNumber = cursor.getStringValue(Sms.ADDRESS) ?: return@queryCursor
        val blocked = false //blockStatus.getOrPut(senderNumber) { isNumberBlocked(senderNumber, blockedNumbers) }
        if (blocked) {
            return@queryCursor
        }

        val namePhoto = getNameAndPhotoFromPhoneNumber(senderNumber)
        val photoUri = namePhoto.photoUri ?: ""
        val participants = senderNumber.split(ADDRESS_SEPARATOR).map { number ->
            val participantPhoto = getNameAndPhotoFromPhoneNumber(number)
            SimpleContact(
                rawId = 0,
                contactId = 0,
                name = participantPhoto.name,
                photoUri = photoUri,
                phoneNumbers = arrayListOf(PhoneNumber(number, 0, "", number)),
                birthdays = ArrayList(),
                anniversaries = ArrayList()
            )
        }

        result.add(
            Message(
                id = cursor.getLongValue(Sms._ID),
                body = cursor.getStringValue(Sms.BODY),
                type = cursor.getIntValue(Sms.TYPE),
                status = cursor.getIntValue(Sms.STATUS),
                participants = ArrayList(participants),
                date = (cursor.getLongValue(Sms.DATE) / 1000).toInt(),
                read = cursor.getIntValue(Sms.READ) == 1,
                threadId = cursor.getLongValue(Sms.THREAD_ID),
                isMMS = false,
                attachment = null,
                senderPhoneNumber = senderNumber,
                senderName = namePhoto.name,
                senderPhotoUri = photoUri,
                subscriptionId = cursor.getIntValueOr(
                    key = Sms.SUBSCRIPTION_ID,
                    defaultValue = SubscriptionManager.INVALID_SUBSCRIPTION_ID
                )
            )
        )
    }

    result.addAll(getMMS(threadId, sortOrder, dateFrom))

    return ArrayList(
        result
            .filter { it.participants.isNotEmpty() }
            .sortedWith(compareBy<Message> { it.date }.thenBy { it.id })
            .takeLast(limit)
    )
}

// jakmile má zpráva víc příjemců nebo přílohu, je to MMS
private fun Context.getMMS(
    threadId: Long,
    sortOrder: String?,
    dateFrom: Int,
): ArrayList<Message> {
    val projection = arrayOf(
        Mms._ID,
        Mms.DATE,
        Mms.READ,
        Mms.MESSAGE_BOX,
        Mms.THREAD_ID,
        Mms.SUBSCRIPTION_ID,
        Mms.STATUS
    )

    // datum v tabulce MMS je v sekundách (u SMS v ms)
    val selection = if (dateFrom == -1) {
        "${Sms.THREAD_ID} = ?"
    } else {
        "${Sms.THREAD_ID} = ? AND ${Sms.DATE} < ${dateFrom.toLong()}"
    }
    val selectionArgs = arrayOf(threadId.toString())

    val participants = getThreadParticipants(threadId)
    val messages = ArrayList<Message>()
    queryCursor(
        Mms.CONTENT_URI, projection, selection, selectionArgs, sortOrder, showErrors = true
    ) { cursor ->
        val mmsId = cursor.getLongValue(Mms._ID)
        val type = cursor.getIntValue(Mms.MESSAGE_BOX)
        val attachment = getMmsAttachment(mmsId)

        var senderNumber = ""
        var senderName = ""
        var senderPhotoUri = ""
        if (type != Mms.MESSAGE_BOX_SENT && type != Mms.MESSAGE_BOX_FAILED) {
            senderNumber = getMMSSender(mmsId)
            val namePhoto = getNameAndPhotoFromPhoneNumber(senderNumber)
            senderName = namePhoto.name
            senderPhotoUri = namePhoto.photoUri ?: ""
        }

        messages.add(
            Message(
                id = mmsId,
                body = attachment.text,
                type = type,
                status = cursor.getIntValue(Mms.STATUS),
                participants = ArrayList(participants),
                date = cursor.getLongValue(Mms.DATE).toInt(),
                read = cursor.getIntValue(Mms.READ) == 1,
                threadId = cursor.getLongValue(Mms.THREAD_ID),
                isMMS = true,
                attachment = attachment,
                senderPhoneNumber = senderNumber,
                senderName = senderName,
                senderPhotoUri = senderPhotoUri,
                subscriptionId = cursor.getIntValue(Mms.SUBSCRIPTION_ID)
            )
        )
    }

    return messages
}

private fun Context.getMMSSender(msgId: Long): String {
    val uri = "${Mms.CONTENT_URI}/$msgId/addr".toUri()
    try {
        val cursor = contentResolver.query(
            uri,
            arrayOf(Mms.Addr.ADDRESS),
            "${Mms.Addr.TYPE} = ?",
            arrayOf(PDU_HEADER_FROM.toString()),
            null
        )
        cursor?.use {
            if (it.moveToFirst()) {
                return it.getStringValue(Mms.Addr.ADDRESS)
            }
        }
    } catch (_: Exception) {
    }
    return ""
}

// Zjednodušeno: bez čtení názvů souborů ze SMIL (vykreslují se jen obrázky a videa).
private fun Context.getMmsAttachment(id: Long): MessageAttachment {
    val uri = if (isQPlus()) Mms.Part.CONTENT_URI else "content://mms/part".toUri()
    val projection = arrayOf(Mms._ID, Mms.Part.CONTENT_TYPE, Mms.Part.TEXT)
    val selection = "${Mms.Part.MSG_ID} = ?"
    val selectionArgs = arrayOf(id.toString())
    val messageAttachment = MessageAttachment(id, "", arrayListOf())

    queryCursor(uri, projection, selection, selectionArgs, showErrors = true) { cursor ->
        val partId = cursor.getLongValue(Mms._ID)
        val mimetype = cursor.getStringValue(Mms.Part.CONTENT_TYPE)
        when {
            mimetype == "text/plain" -> {
                messageAttachment.text = cursor
                    .getStringValue(Mms.Part.TEXT)
                    ?.take(MAX_MESSAGE_LENGTH)
                    .orEmpty()
            }

            mimetype != "application/smil" -> {
                messageAttachment.attachments.add(
                    Attachment(
                        id = partId,
                        messageId = id,
                        uriString = Uri.withAppendedPath(uri, partId.toString()).toString(),
                        mimetype = mimetype,
                        width = 0,
                        height = 0,
                        filename = ""
                    )
                )
            }
        }
    }

    return messageAttachment
}

fun Context.getThreadParticipants(threadId: Long): ArrayList<SimpleContact> {
    val recipientIds = getThreadRecipientIds(threadId)
    val phoneNumbers = getThreadPhoneNumbers(recipientIds)

    val participants = ArrayList<SimpleContact>()
    recipientIds.zip(phoneNumbers).forEach { (addressId, number) ->
        val namePhoto = getNameAndPhotoFromPhoneNumber(number)
        participants.add(
            SimpleContact(
                rawId = addressId,
                contactId = addressId,
                name = namePhoto.name,
                photoUri = namePhoto.photoUri ?: "",
                phoneNumbers = arrayListOf(PhoneNumber(number, 0, "", number)),
                birthdays = ArrayList(),
                anniversaries = ArrayList()
            )
        )
    }
    return participants
}

private fun Context.getThreadRecipientIds(threadId: Long): List<Int> {
    val recipientIds = ArrayList<Int>()
    queryCursor(
        uri = "${MmsSms.CONTENT_CONVERSATIONS_URI}?simple=true".toUri(),
        projection = arrayOf(ThreadsColumns.RECIPIENT_IDS),
        selection = "${Mms._ID} = ?",
        selectionArgs = arrayOf(threadId.toString()),
        showErrors = true
    ) { cursor ->
        cursor.getStringValue(ThreadsColumns.RECIPIENT_IDS)
            .split(" ")
            .filter { it.areDigitsOnly() }
            .forEach { recipientIds.add(it.toInt()) }
    }
    return recipientIds
}
