package cz.mts.phone.helpers

import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds
import android.text.TextUtils
import cz.mts.base.activities.BaseSimpleActivity
import cz.mts.base.extensions.*
import cz.mts.base.helpers.PhoneNumberHelper.areSamePhoneNumber
import cz.mts.base.models.contacts.Contact
import cz.mts.phone.dialogs.SelectSendTargetDialog
import cz.mts.phone.models.PhonePickerItem
import cz.mts.phone.models.PhoneTypeUi
import cz.mts.phone.models.SendTarget

object SmsTargetHelper {

    fun resolveAndSend(activity: BaseSimpleActivity, contacts: List<Contact>, preferredNumber: String? = null) {
        resolve(
            activity, contacts, preferredNumber,
            showPicker = { items, onConfirm -> SelectSendTargetDialog(activity, items, onConfirm) },
            onResolved = { send(activity, it) }
        )
    }

    fun send(activity: BaseSimpleActivity, target: SendTarget) {
        when (target) {
            is SendTarget.Numbers -> activity.launchSendSMSIntent(TextUtils.join(";", target.numbers))
            is SendTarget.EmailAddress -> try {
                activity.startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", target.address, null)))
            } catch (e: Exception) {
                activity.toast(e.message.toString())
            }
        }
    }

    private fun emailTypeText(activity: BaseSimpleActivity, type: Int, label: String): String = when (type) {
        CommonDataKinds.Email.TYPE_HOME -> activity.getString(cz.mts.base.R.string.home)
        CommonDataKinds.Email.TYPE_WORK -> activity.getString(cz.mts.base.R.string.work)
        CommonDataKinds.Email.TYPE_MOBILE -> activity.getString(cz.mts.base.R.string.mobile)
        CommonDataKinds.Email.TYPE_CUSTOM -> label.ifEmpty { activity.getString(cz.mts.base.R.string.custom) }
        else -> activity.getString(cz.mts.base.R.string.other)
    }

    fun resolve(
        activity: BaseSimpleActivity,
        contacts: List<Contact>,
        preferredNumber: String? = null,
        showPicker: (List<PhonePickerItem>, (SendTarget) -> Unit) -> Unit,
        onResolved: (SendTarget) -> Unit
    ) {
        if (contacts.isEmpty()) return

        // e-maily se nabízejí jen při označeném jednom kontaktu
        val emails = if (contacts.size == 1) {
            contacts.first().emails
                .filter { it.value.isNotBlank() }
                .distinctBy { it.value.trim().lowercase() }
        } else {
            emptyList()
        }

        if (emails.isEmpty() && contacts.all { it.phoneNumbers.size == 1 }) {
            val numbers = contacts
                .mapNotNull { it.phoneNumbers.first().normalizedNumber }
                .distinct()

            if (numbers.isNotEmpty()) {
                onResolved(SendTarget.Numbers(numbers))
            }
            return
        }

        val pickerItems = mutableListOf<PhonePickerItem>()

        contacts.forEach { contact ->
            pickerItems += PhonePickerItem.Header(
                contactId = contact.id,
                contactName = contact.getNameToDisplay()
            )

            val numbers = contact.phoneNumbers
            val preferredIdx = preferredNumber
                ?.takeIf { it.isNotBlank() }
                ?.let { p -> numbers.indexOfFirst { areSamePhoneNumber(it.value, p) } }
                ?: -1
            val primaryIdx = numbers.indexOfFirst { it.isPrimary }
            val selectedIdx = when {
                numbers.size == 1 -> 0
                preferredIdx >= 0 -> preferredIdx
                else -> primaryIdx   // může být -1 = nic nepředvybráno
            }

            numbers.forEachIndexed { idx, phone ->
                pickerItems += PhonePickerItem.Number(
                    contactId = contact.id,
                    contactName = contact.getNameToDisplay(),
                    phone = phone,
                    type = PhoneTypeUi(
                        rawType = phone.type,
                        label = " - " + activity.getPhoneNumberTypeText(phone.type, phone.label)
                    ),
                isSelected = idx == selectedIdx
                )
            }

            // e-maily jako další možnosti; předvybraný je jen, když kontakt nemá žádné číslo
            emails.forEach { mail ->
                pickerItems += PhonePickerItem.Email(
                    contactId = contact.id,
                    contactName = contact.getNameToDisplay(),
                    address = mail.value.trim(),
                    typeLabel = emailTypeText(activity, mail.type, mail.label),
                    isSelected = numbers.isEmpty() && emails.size == 1
                )
            }
        }
        showPicker(pickerItems, onResolved)
    }

}
