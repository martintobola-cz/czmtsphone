package cz.mts.base.extensions

import android.annotation.TargetApi
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import cz.mts.base.R
import cz.mts.base.databases.ContactsDatabase
import cz.mts.base.helpers.*
import cz.mts.base.helpers.PhoneNumberHelper.toE164OrNull
import cz.mts.base.interfaces.ContactsDao
import cz.mts.base.interfaces.GroupsDao
import cz.mts.base.models.contacts.Contact
import cz.mts.base.models.contacts.ContactSource
import cz.mts.base.models.contacts.Organization

val Context.contactsDB: ContactsDao get() = ContactsDatabase.getInstance(applicationContext).ContactsDao()

val Context.groupsDB: GroupsDao get() = ContactsDatabase.getInstance(applicationContext).GroupsDao()

fun Context.getEmptyContact(): Contact {
    val originalContactSource = if (hasContactPermissions()) baseConfig.lastUsedContactSource else MTS_PHONE
    val organization = Organization("", "")
    return Contact(
        0, "", "", "", "", "", "", "", ArrayList(), ArrayList(), ArrayList(), ArrayList(), originalContactSource, 0, 0, "",
        null, "", ArrayList(), organization, ArrayList(), ArrayList(), DEFAULT_MIMETYPE, null
    )
}

fun Context.hasContactPermissions() = hasPermission(PERMISSION_READ_CONTACTS) && hasPermission(PERMISSION_WRITE_CONTACTS)

fun Context.getVisibleContactSources(): ArrayList<String> {
    val sources = getAllContactSources()
    val ignoredContactSources = baseConfig.ignoredContactSources
    return ArrayList(sources).filter { !ignoredContactSources.contains(it.getFullIdentifier()) }
        .map { it.name }.toMutableList() as ArrayList<String>
}

fun Context.getAllContactSources(): ArrayList<ContactSource> {
    val sources = ContactsHelper(this).getDeviceContactSources()
    // Přidáme private source jen pokud tam není (neměl by tam být nikdy...)
    if (sources.none { it.type == MTS_PHONE }) {
        sources.add(getPrivateContactSource())
    }
    return ArrayList(sources) // převedeme na ArrayList
}

fun Context.getPrivateContactSource() = ContactSource(MTS_PHONE, MTS_PHONE, getString(R.string.phone_storage_hidden))

fun Context.isContactBlocked(contact: Contact, callback: (Boolean) -> Unit) {
    val region = appLocaleCountry()
    // nepřevoditelná čísla blokovat nejdou, do vyhodnocení se nepočítají
    val numbers = contact.phoneNumbers.mapNotNull { toE164OrNull(it.value, region, region) }
    getBlockedNumbersWithContact { blockedNumbersWithContact ->
        val blocked = blockedNumbersWithContact
            .map { toE164OrNull(it.number, region, region) ?: it.number }
            .toHashSet()
        callback(numbers.isNotEmpty() && numbers.all { it in blocked })
    }
}

@TargetApi(Build.VERSION_CODES.N)
fun Context.blockContact(contact: Contact, callback: (Boolean) -> Unit) =
    applyContactBlocking(contact, { addBlockedNumber(it) }, callback)

@TargetApi(Build.VERSION_CODES.N)
fun Context.unblockContact(contact: Contact, callback: (Boolean) -> Unit) =
    applyContactBlocking(contact, { deleteBlockedNumber(it) }, callback)

private fun Context.applyContactBlocking(
    contact: Contact,
    action: (String) -> Boolean,
    callback: (Boolean) -> Unit
) {
    ensureBackgroundThread {
        val region = appLocaleCountry()
        val converted = contact.phoneNumbers.map { toE164OrNull(it.value, region, region) }
        var success = converted.isNotEmpty() && converted.none { it == null }
        // distinct: stejné číslo bývá v kontaktu víckrát (různé zápisy)
        converted.filterNotNull().distinct().forEach { number ->
            if (!action(number)) success = false
        }
        Handler(Looper.getMainLooper()).post { callback(success) }
    }
}
