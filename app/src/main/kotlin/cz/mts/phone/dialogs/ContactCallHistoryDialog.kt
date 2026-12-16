package cz.mts.phone.dialogs

import android.provider.CallLog.Calls
import android.telecom.PhoneAccountHandle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import cz.mts.base.extensions.*
import cz.mts.base.helpers.PhoneNumberHelper.areSamePhoneNumber
import cz.mts.base.helpers.PhoneNumberHelper.numberForRecents
import cz.mts.base.helpers.SimpleContactsHelper
import cz.mts.base.models.contacts.Contact
import cz.mts.phone.R
import cz.mts.phone.activities.SimpleActivity
import cz.mts.phone.activities.mtsGlobalAll
import cz.mts.phone.adapters.ContactCallHistoryAdapter
import cz.mts.phone.databinding.DialogContactCallHistoryBinding
import cz.mts.phone.fragments.RecentsFragment
import cz.mts.phone.helpers.SmsTargetHelper
import cz.mts.phone.models.RecentCall
import cz.mts.base.extensions.baseConfig as config
import cz.mts.base.helpers.PhoneNumberHelper.getCountryAndDescriptionWithFlag
import cz.mts.base.helpers.PhoneNumberHelper.normalizeDigitsOnly
import cz.mts.base.helpers.PhoneNumberHelper.toE164OrNull
import cz.mts.phone.activities.FakeActivity
import cz.mts.phone.helpers.*   // recentsRegion, getCallFilterInfo, checkNumberForRating (jako v mtsGlobalAll)

/**
 * Zdrojem dat je běžící RecentsFragment: dialog si na startu vezme aktuální
 * (třeba jen částečně načtený) seznam a zaregistruje se na
 * [RecentsFragment.onKnownContactCallsChanged], takže se řádky doplňují postupně
 * i v případě, že recents na pozadí ještě dobíhá.
 */
class ContactCallHistoryDialog(
    private val activity: SimpleActivity,
    private val recentsFragment: RecentsFragment,
    private val contactName: String,
    private val sUri : String?,
    private val iContact: Int, //0 číslo, 1, hidden call, 2 uložený kontakt
    private val phoneHandler: PhoneAccountHandle?,
    private val contact: Contact?, //mtsGlobalAll.showNumberPickerDialog(activity, contact, -2)
    private val recent: RecentCall? //mtsGlobalAll.mtsCallRecentCall(activity, recent, -2, false)
) {

    private val binding = DialogContactCallHistoryBinding.inflate(LayoutInflater.from(activity))
    private val adapter = ContactCallHistoryAdapter(activity)
    private var headerFilled = false
    private var currentCalls: List<RecentCall> = emptyList()
    private var infoFilled = false


    init {
        binding.contactHistoryList.layoutManager = LinearLayoutManager(activity)
        binding.contactHistoryList.adapter = adapter

        binding.contactHistoryName.apply {
            text = if (iContact != 0) contactName
                   else numberForRecents(contactName, format = activity.config.formatPhoneNumbers, activity.appLocaleCountry())
            setTextColor(activity.getProperTextColor())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, activity.getTextSize() * 1.1f)
        }

        setupStatsIcons()
        refreshList(iContact, phoneHandler)

        recentsFragment.onKnownContactCallsChanged = { activity.runOnUiThread { refreshList(iContact, phoneHandler) } }

        val builder = AlertDialog.Builder(activity)
            .setView(binding.root)
            .setPositiveButton(R.string.dialog_close) { _, _ -> mtsGlobalAll.resetVars() }
            .setNeutralButton(R.string.dialog_sms) { _, _ -> sendSms() }

        if (!activity.config.disableThirdDialogButton) {
            builder.setNegativeButton(R.string.dialog_call) { _, _ -> makeCall() }
        }
        else builder.setNegativeButton("⧉  ") { _, _ -> activity.copyToClipboard(numberOf(recent ?: currentCalls.firstOrNull()))}

        val dialog = builder.create()

        dialog.setOnDismissListener {
            // uvolníme napojení na fragment, ať dialog po zavření dál neposlouchá
            if (recentsFragment.onKnownContactCallsChanged != null) {
                recentsFragment.onKnownContactCallsChanged = null
            }
        }

        dialog.show()
        activity.styleDialog(dialog)

        val bisUnknown = iContact == 1 // skryté číslo
        if (bisUnknown) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.visibility = View.GONE  // SMS
        }
        // Volat nelze ani bez cíle hovoru
        if (bisUnknown || (recent == null && contact == null)) {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.visibility = View.GONE // Call
        }
    }

    private fun numberOf(call: RecentCall?) = call?.specificNumber?.ifBlank { call.phoneNumber } ?: ""

    private fun makeCall() {
        // recent z vnějšku má přednost, jinak nejnovější záznam z historie
        val target = recent ?: currentCalls.firstOrNull()
        when {
            target != null -> mtsGlobalAll.mtsCallRecentCall(activity, target, -2, false)
            contact != null -> mtsGlobalAll.showNumberPickerDialog(activity, contact, -2)
        }
    }

    private fun sendSms() {
        // samotné číslo (bez kontaktu)
        if (iContact == 0) {
            mtsGlobalAll.sendSMS(activity, recent?.let { numberOf(it) } ?: contactName)
            return
        }

        // různá čísla z historie (shodná čísla s jinou předvolbou se počítají jako jedno)
        val numbers = mutableListOf<String>()
        currentCalls.map { numberOf(it) }.filter { it.isNotBlank() }.forEach { n ->
            if (numbers.none { areSamePhoneNumber(it, n) }) numbers.add(n)
        }

        when {
            numbers.size == 1 -> mtsGlobalAll.sendSMS(activity, numbers[0])
            contact != null -> SmsTargetHelper.resolveAndSend(
                activity, listOf(contact),
                preferredNumber = currentCalls.firstOrNull()?.let { numberOf(it) } ?: recent?.let { numberOf(it) }
            )
            numbers.isNotEmpty() -> mtsGlobalAll.sendSMS(activity, numbers[0])           // pojistka
        }
    }

    private fun refreshList(iContact: Int, phoneHandler: PhoneAccountHandle?) {
        val calls = recentsFragment.getCallsForNumberOrContact(contactName, iContact, phoneHandler)
        currentCalls = calls
        fillCountryAndSpam()
        adapter.submitList(calls)
        updateStats(calls)

        if (!headerFilled) {
            val photoUri = sUri?: calls.firstOrNull()?.photoUri.orEmpty()
            fillAvatar(photoUri)
            headerFilled = true
        }
    }

    private fun setupStatsIcons() {
        val res = activity.resources
        val theme = activity.theme
        binding.contactHistoryIncomingIcon.setImageDrawable(
            res.getColoredDrawableWithColor(R.drawable.ic_call_received_vector, res.getColor(R.color.color_incoming_call, theme))
        )
        binding.contactHistoryOutgoingIcon.setImageDrawable(
            res.getColoredDrawableWithColor(R.drawable.ic_call_made_vector, res.getColor(R.color.color_outgoing_call, theme))
        )
        binding.contactHistoryMissedIcon.setImageDrawable(
            res.getColoredDrawableWithColor(R.drawable.ic_call_missed_vector, res.getColor(R.color.color_missed_call, theme))
        )
    }

    // Počty se přepočítávají při každém refreshList(), takže se doplňují postupně s tím, jak recents dobíhá.
    private fun updateStats(calls: List<cz.mts.phone.models.RecentCall>) {
        var outgoing = 0
        var missed = 0
        var incoming = 0
        calls.forEach {
            when (it.type) {
                Calls.OUTGOING_TYPE -> outgoing++
                Calls.MISSED_TYPE -> missed++
                else -> incoming++
            }
        }
        val textColor = activity.getProperTextColor()
        binding.contactHistoryIncomingCount.text = incoming.toString()
        binding.contactHistoryIncomingCount.setTextColor(textColor)
        binding.contactHistoryOutgoingCount.text = outgoing.toString()
        binding.contactHistoryOutgoingCount.setTextColor(textColor)
        binding.contactHistoryMissedCount.text = missed.toString()
        binding.contactHistoryMissedCount.setTextColor(textColor)
    }

    private fun fillAvatar(photoUri: String) {
        val avatarSizePx = activity.getIconSizePx()

        binding.contactHistoryAvatar.layoutParams = binding.contactHistoryAvatar.layoutParams.apply {
            width = avatarSizePx
            height = avatarSizePx
        }

        // photoUri prázdné => loadContactImage sám spadne na fallback ikonu (viz SimpleContactsHelper)
        SimpleContactsHelper(activity).loadContactImage(photoUri, binding.contactHistoryAvatar, contactName, null, false)
    }

    private fun fillCountryAndSpam() {
        if (infoFilled || iContact == 1) return   // skryté číslo: nic

        // zdroj čísla: recent z vnějšku, jinak nejnovější hovor z historie
        val source = recent ?: currentCalls.firstOrNull()
        val rawNumber = normalizeDigitsOnly(
            source?.let { it.normalizedPhoneNumber.ifBlank { it.phoneNumber } }
                ?: if (iContact == 0) contactName else ""
        )
        if (rawNumber.isBlank()) return   // historie ještě nedoběhla, zkusí se při dalším refreshList
        infoFilled = true

        val textColor = activity.getProperTextColor()
        val rawCountry = if (source != null) recentsRegion(source.region, source.simID, activity.appLocaleCountry())
        else activity.appLocaleCountry()

        binding.country.apply {
            setTextColor(textColor)
            text = getCountryAndDescriptionWithFlag(rawNumber, rawCountry, activity.appLocale(), true)
            visibility = View.VISIBLE
        }

        // spamcheck jen pro číslo, které není v kontaktech
        if (iContact != 0) return

        val spam = binding.spamRate
        spam.visibility = View.VISIBLE
        spam.text = "∴"   // signál, že se zde testuje na spam
        spam.setTextColor(activity.getProperPrimaryColor())

        val e164 = toE164OrNull(rawNumber, rawCountry, activity.appLocaleCountry()) ?: ""
        getCallFilterInfo(activity.applicationContext, rawNumber, e164, rawCountry) { result ->
            if (result == null || !spam.isAttachedToWindow) return@getCallFilterInfo
            val pin = checkNumberForRating(result, rawNumber, true)
            if (pin.text.isNotBlank()) spam.text = pin.text
            spam.setOnClickListener {
                when {
                    pin.spamCheckSource == -999 -> activity.toast(result.error)
                    spam.text == "∴" -> activity.toast("Spamcheck is enabled")
                    else -> FakeActivity.start(activity, rawNumber, pin.spamCheckSource)
                }
            }
        }
    }
}
