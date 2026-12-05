package cz.mts.phone.helpers

import android.content.ContentValues
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.Data
import cz.mts.base.helpers.LocalContactsHelper
import cz.mts.base.helpers.MTS_PHONE   // uprav import podle toho, kde MTS_PHONE leží
import cz.mts.base.helpers.ensureBackgroundThread

/**
 * Helper pro čtení a zápis jen pole poznámky kontaktu.
 * Volatelný odkudkoliv v projektu. Při jakékoliv chybě vrací null / false, nikdy nevyhazuje výjimku.
 *
 * source == MTS_PHONE -> interní kontakt (Room DB)
 * jinak               -> systémový kontakt (ContactsContract)
 */
object ContactNotesHelper {

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun isMainThread() = Looper.myLooper() == Looper.getMainLooper()

    private fun isInternal(source: String?) = source == MTS_PHONE

    // ───────────── Asynchronní API (libovolné vlákno) ─────────────

    /** Callback běží vždy na UI vlákně. null = kontakt neexistuje / chyba. */
    fun getNotesAsync(
        context: Context,
        contactId: Long,
        source: String?,
        callback: (String?) -> Unit
    ) {
        val appContext = context.applicationContext
        ensureBackgroundThread {
            val result = getNotes(appContext, contactId, source)
            mainHandler.post { callback(result) }
        }
    }

    /** Callback běží vždy na UI vlákně. */
    fun saveNotesAsync(
        context: Context,
        contactId: Long,
        source: String?,
        notes: String,
        callback: ((Boolean) -> Unit)? = null
    ) {
        if (contactId == 0L) {
            callback?.invoke(true)
            return
        }
        val appContext = context.applicationContext
        ensureBackgroundThread {
            val ok = saveNotes(appContext, contactId, source, notes)
            if (callback != null) mainHandler.post { callback(ok) }
        }
    }

    // ───────────── Synchronní API (jen mimo UI vlákno) ─────────────

    /** Na UI vlákně vrací null (nikdy neblokuje). */
    fun getNotes(context: Context, contactId: Long, source: String?): String? {
        val id = contactId.toInt()
        if (id == 0 || isMainThread()) return null
        val appContext = context.applicationContext
        return try {
            if (isInternal(source)) {
                LocalContactsHelper(appContext).getContactWithId(id)?.notes
            } else {
                getSystemNotes(appContext, id)
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Na UI vlákně vrací false (nikdy neblokuje). */
    fun saveNotes(context: Context, contactId: Long, source: String?, notes: String): Boolean {
        val id = contactId.toInt()
        if (id == 0 || isMainThread()) return false
        val appContext = context.applicationContext
        return try {
            if (isInternal(source)) {
                saveLocalNotes(appContext, id, notes)
            } else {
                saveSystemNotes(appContext, id, notes)
            }
        } catch (e: Exception) {
            false
        }
    }

    // ───────────── Interní: Room ─────────────

    private fun saveLocalNotes(context: Context, contactId: Int, notes: String): Boolean {
        val helper = LocalContactsHelper(context)
        // Načteme aktuální stav z DB, ať nepřepíšeme ostatní pole zastaralými daty
        val current = helper.getContactWithId(contactId) ?: return false
        if (current.notes == notes) return true
        return helper.insertOrUpdateContact(current.copy(notes = notes))
    }

    // ───────────── Interní: systémové (ContactsContract) ─────────────

    private fun getSystemNotes(context: Context, rawContactId: Int): String? {
        context.contentResolver.query(
            Data.CONTENT_URI,
            arrayOf(Note.NOTE),
            "${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ?",
            arrayOf(rawContactId.toString(), Note.CONTENT_ITEM_TYPE),
            null
        )?.use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
        }
        return null
    }

    private fun saveSystemNotes(context: Context, rawContactId: Int, notes: String): Boolean {
        val resolver = context.contentResolver
        val selection = "${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ?"
        val args = arrayOf(rawContactId.toString(), Note.CONTENT_ITEM_TYPE)

        var existingDataId: Long? = null
        resolver.query(Data.CONTENT_URI, arrayOf(Data._ID), selection, args, null)?.use { cursor ->
            if (cursor.moveToFirst()) existingDataId = cursor.getLong(0)
        } ?: return false   // provider nedostupný / chybí oprávnění

        val dataId = existingDataId
        return when {
            // Prázdná poznámka -> řádek odstraníme
            notes.isBlank() -> {
                if (dataId == null) true
                else resolver.delete(Data.CONTENT_URI, "${Data._ID} = ?", arrayOf(dataId.toString())) > 0
            }
            // Existující řádek -> update
            dataId != null -> {
                val values = ContentValues().apply { put(Note.NOTE, notes) }
                resolver.update(Data.CONTENT_URI, values, "${Data._ID} = ?", arrayOf(dataId.toString())) > 0
            }
            // Žádný řádek -> insert
            else -> {
                val values = ContentValues().apply {
                    put(Data.RAW_CONTACT_ID, rawContactId)
                    put(Data.MIMETYPE, Note.CONTENT_ITEM_TYPE)
                    put(Note.NOTE, notes)
                }
                resolver.insert(Data.CONTENT_URI, values) != null
            }
        }
    }
}
