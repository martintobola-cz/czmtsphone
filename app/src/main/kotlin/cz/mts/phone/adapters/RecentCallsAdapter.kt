package cz.mts.phone.adapters

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.provider.CallLog.Calls
import android.telecom.PhoneAccountHandle
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.bumptech.glide.Glide
import cz.mts.base.adapters.MyRecyclerViewListAdapter
import cz.mts.base.dialogs.ConfirmationDialog
import cz.mts.base.extensions.*
import cz.mts.base.helpers.*
import cz.mts.base.helpers.PhoneNumberHelper.getFlagForRecents
import cz.mts.base.helpers.PhoneNumberHelper.normalizeDigitsOnly
import cz.mts.base.helpers.PhoneNumberHelper.normalizeRegionOrNull
import cz.mts.base.helpers.PhoneNumberHelper.numberForRecents
import cz.mts.base.helpers.PhoneNumberHelper.toE164OrNull
import cz.mts.base.models.contacts.Contact
import cz.mts.base.views.MyRecyclerView
import cz.mts.phone.R
import cz.mts.phone.activities.MainActivity
import cz.mts.phone.activities.SimpleActivity
import cz.mts.phone.activities.mtsGlobalAll
import cz.mts.phone.activities.mtsGlobalAll.handleActiveSimSlot
import cz.mts.phone.activities.mtsGlobalAll.numberOfReadySim
import cz.mts.phone.databinding.ItemRecentCallBinding
import cz.mts.phone.databinding.ItemRecentsDateBinding
import cz.mts.phone.dialogs.ContactNotesDialog
import cz.mts.phone.dialogs.ShowGroupedCallsDialog
import cz.mts.phone.dialogs.SpamReportDialog
import cz.mts.phone.extensions.areMultipleSIMsAvailable
import cz.mts.phone.extensions.startContactDetailsIntentY
import cz.mts.phone.helpers.*
import cz.mts.phone.helpers.CacheContacts.bSpamChecking
import cz.mts.phone.models.CallLogItem
import cz.mts.phone.models.RecentCall
import cz.mts.phone.models.SentSmsRecord
import cz.mts.phone.recorder.RecorderLog
import java.lang.Math.abs
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId


class RecentCallsAdapter(
    private val compactMode: Boolean = false,
    activity: SimpleActivity,
    recyclerView: MyRecyclerView,
    private val showOverflowMenu: Boolean,
    itemClick: (Any) -> Unit,
    private val itemDelete: (List<CallLogItem>) -> Unit,
    val profileIconClick: ((Any) -> Unit)? = null,


) : MyRecyclerViewListAdapter<CallLogItem>(activity, recyclerView, RecentCallsDiffCallback(), itemClick) {

    companion object {
        private const val VIEW_TYPE_DATE = 0
        private const val VIEW_TYPE_CALL = 1
        private const val PAYLOAD_DAY_CHANGE = "PAYLOAD_DAY_CHANGE"
        private const val PAYLOAD_HIGHLIGHT = "PAYLOAD_HIGHLIGHT"

    }
    fun getSmsRecord(callId: Int): SentSmsRecord? = smsRecordByCallId[callId]
    // Na úrovni adaptéru – načti jednou a spotřebovávej
//    private var availableSmsRecords = SmsHistoryManager.getAll(activity).toMutableList()
    private var smsRecordByCallId = HashMap<Int, SentSmsRecord>()
    private lateinit var outgoingCallIcon: Drawable
    private lateinit var incomingCallIcon: Drawable
    private lateinit var incomingMissedCallIcon: Drawable
    var appLocaleCountryISO = activity.appLocaleCountry()
    var fontSize: Float = activity.getTextSize()
    var iconSizePx: Int = activity.getIconSizePx()
    var formatPhoneNumbers : Boolean = activity.formatPhoneNumbers()
    private val areMultipleSIMsAvailable = activity.areMultipleSIMsAvailable()
    private var missedCallColor = ResourcesCompat.getColor(resources, R.color.color_missed_call, null)
    private var secondaryTextColor = textColor.adjustAlpha(0.6f)
    private var textToHighlight = ""
    private var durationPadding = resources.getDimension(R.dimen.normal_margin).toInt()
    private var todayCode: String = LocalDate.now().toDayCode()
    private var yesterdayCode: String = LocalDate.now().minusDays(1).toDayCode()
    private var blockedtext = "• " + activity.getString(R.string.number_type3_mts)
    private val initSims = if (mtsGlobalAll.bSimAccountsChecked) 0 else numberOfReadySim(activity)

    init {
        initDrawables()
        setupDragListener(true)
        setHasStableIds(true)
        (recyclerView.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
    }

    override fun getActionMenuId() = R.menu.cab_recent_calls

    override fun prepareActionMode(menu: Menu) {
        //val hasMultipleSIMs = activity.areMultipleSIMsAvailable()
        val selectedItems = getSelectedItems()
        val isOneItemSelected = selectedItems.size == 1
        val contact = if (isOneItemSelected) CacheContacts.findContactByCall(selectedItems.first())
                      else null
      //  val selectedNumber = "tel:${getSelectedPhoneNumber()}"

        menu.apply {
            findItem(R.id.cab_show_call_details).isVisible = isOneItemSelected
            findItem(R.id.cab_view_recents).isVisible = isOneItemSelected
            findItem(R.id.cab_send_sms).isVisible = true
            findItem(R.id.cab_call_sim_1).isVisible = false //hasMultipleSIMs && isOneItemSelected
            findItem(R.id.cab_call_sim_2).isVisible = false //hasMultipleSIMs && isOneItemSelected
            findItem(R.id.cab_remove_default_sim).isVisible = false //isOneItemSelected && (activity.config.getCustomSIM(selectedNumber) ?: "") != ""
            findItem(R.id.cab_block_number).isVisible = isNougatPlus()
            findItem(R.id.cab_add_number).isVisible = isOneItemSelected && contact == null
            findItem(R.id.cab_view_notes).isVisible = isOneItemSelected && contact != null
            findItem(R.id.cab_view_details).isVisible = isOneItemSelected && contact != null
            findItem(R.id.cab_copy_number).isVisible = true
            findItem(R.id.cab_report_spam).isVisible = bSpamChecking && contact == null  && isOneItemSelected
        }
    }

    override fun actionItemPressed(id: Int) {

        if (id == R.id.cab_select_all) {
            toggleSelectAll()
            return
        }

        if (selectedKeys.isEmpty()) {
            return
        }

        when (id) {
            R.id.cab_show_call_details -> showCallDetails()
            R.id.cab_view_recents -> viewContactRecentCalls()
            R.id.cab_call_sim_1 -> callContact(true)
            R.id.cab_call_sim_2 -> callContact(false)
      //MTSXXX      R.id.cab_remove_default_sim -> removeDefaultSIM()
            R.id.cab_block_number -> tryBlocking()
            R.id.cab_add_number -> addNumberToContact()
            R.id.cab_send_sms -> sendSMS()
            R.id.cab_copy_number -> copyNumber()
            R.id.cab_remove -> askConfirmRemove()
            R.id.cab_report_spam -> reportSpam()
            R.id.cab_view_notes -> viewNoteForContact()
//            R.id.cab_select_all -> toggleSelectAll()
            R.id.cab_view_details -> launchContactDetailsIntent(getSelectedItems().first())
        }
    }

    private fun viewNoteForContact(recentCallX: RecentCall? = null) {
        val recentCall = recentCallX ?: getSelectedItems().firstOrNull() ?: return
        val contact = CacheContacts.findContactByCall(recentCall)
        if (contact != null)
           ContactNotesDialog(activity as SimpleActivity, contact.getNameToDisplay(), contact.photoUri, contact.rawId.toLong(), contact.source)
    }


    private fun viewContactRecentCalls() {
        val recentCall = getSelectedItems().firstOrNull() ?: return
        val contact = CacheContacts.findContactByCall(recentCall)
        viewContactRecentCalls(contact, recentCall)
        //finishActMode()
    }

    private fun viewContactRecentCalls(contact: Contact?, recentCall : RecentCall) {
        val sNameOrNumber = if (recentCall.isUnknownNumber) recentCall.name
                            else contact?.getNameToDisplay() ?: recentCall.phoneNumber
        val mainActivity = activity as? MainActivity ?: return
        val handleOfRecent: PhoneAccountHandle? = if (mtsGlobalAll.iSaveSim in 0..1) handleActiveSimSlot[mtsGlobalAll.iSaveSim] else null
        if (contact != null) mainActivity.showContactCallHistory(sNameOrNumber, contact.photoUri, 2, handleOfRecent, contact, recentCall) //známý kontakt
          else if (recentCall.isUnknownNumber) mainActivity.showContactCallHistory(sNameOrNumber, null, 1, handleOfRecent, null, recentCall) //skryté volání
          else mainActivity.showContactCallHistory(sNameOrNumber, null, 0, handleOfRecent, null, recentCall) //kontakt nemáme uložený; původně mainActivity.viewContactInRecents(sNameOrNumber) //číslo
    }

    private fun checkForSpam() {
        numberOfReadySim(activity)
        val recentCall = getSelectedItems().firstOrNull() ?: return
        val sNumber = recentCall.normalizedPhoneNumber.ifBlank { recentCall.phoneNumber }
        val start = System.nanoTime()
        val region = recentsRegion(recentCall.region, recentCall.simID, appLocaleCountryISO)
        val e164phoneNumber = toE164OrNull(sNumber, region, appLocaleCountryISO) ?: ""
        getCallFilterInfo(activity.applicationContext, sNumber, e164phoneNumber, region) { result ->
                if (result != null) {
                    val end = System.nanoTime()
                    val durationMs = (end - start) / 1_000_000
                    var sResult = result.toString().replaceFirst("CallFilterResult(", "")
                    sResult = sResult.replace(", ", "\n")
                    sResult = sResult.replace(")", "")
                    val sText = (if (result.ok) "✅ OK\n" else "❌ Error\n") +
                        "\nIN:\nrawNumber: " + sNumber +
                        "\ne164Number: " + e164phoneNumber +
                        "\nregion: " + region +
                        "\n\nOUT:\n" + sResult +
                        "\n\nDuration:\n" + durationMs.toString() + " ms"
                    mtsGlobalAll.showMyAlertDialog(
                        activity,
                        sText,
                        "",
                        false,
                        0
                    )

                }
        }
    }

    private fun reportSpam() {
        numberOfReadySim(activity)
        val recentCall = getSelectedItems().firstOrNull() ?: return
        val isEnabledForReport = DebugFlag.isDebugMode() || recentCall.type == Calls.INCOMING_TYPE || recentCall.type == Calls.REJECTED_TYPE || recentCall.type == Calls.BLOCKED_TYPE
//        INCOMING_TYPE   - an incoming call which the user answered.
//        OUTGOING_TYPE   - an outgoing call which was placed by the user.
//        MISSED_TYPE   - a call that rang without the user answering it.
//        VOICEMAIL_TYPE   - a call log entry associated with voicemail.
//        REJECTED_TYPE   - an incoming call rejected by the user.
//        BLOCKED_TYPE   - the call was blocked by a CallScreeningService or the system block list.
//        ANSWERED_EXTERNALLY_TYPE   - used for SIM twinning scenarios where a call may have

        if (!isEnabledForReport) return

//        val phoneNumber = getSelectedPhoneNumber() ?: return
        val phoneNumber = recentCall.normalizedPhoneNumber.ifBlank { recentCall.phoneNumber }
        val region = recentsRegion(recentCall.region, recentCall.simID, appLocaleCountryISO)
        val e164phoneNumber = toE164OrNull(phoneNumber, region, appLocaleCountryISO) ?: ""
        val callDateTime = recentCall.startTS
        val displayNumber = if (phoneNumber == e164phoneNumber) e164phoneNumber
                            else if (e164phoneNumber.isNotBlank()) "$phoneNumber (E164 format:$e164phoneNumber)"
                            else "$phoneNumber (E164 format: ?)"

        SpamReportDialog.show(activity, displayNumber, object : SpamReportDialog.SpamReportDialogCallback {
            override fun onConfirmed(subject: String, comment: String) {
                val subjectForApi = if (subject == "Silent_call") "Other" else subject
                val robocall = (subject == "Silent_call")
                sendSpamReport(e164phoneNumber, subjectForApi, comment, callDateTime, robocall)
            }
        })
    }
    private fun sendSpamReport(e164phoneNumber: String, subject: String, comment: String, callDateTime: Long, robocall : Boolean) {
        val region = "" //shválně se nuluje, protože si nejsem jist formátem, ať si to zjistí z e164phoneNumber
        val start = System.nanoTime()

        reportSpamNumber(
            activity.applicationContext,
            e164phoneNumber,
            subject,
            robocall,
            comment,
            callDateTime,
            region
        ) { r ->
            val durationMs = (System.nanoTime() - start) / 1_000_000

            var sResult = r.toString().replaceFirst("SpamReportResult(", "")
            sResult = sResult.replace(", ", "\n")
            sResult = sResult.replace(")", "")

            val sText = (if (r.ok) "✅ OK\n" else "❌ Error\n") +
                "\nIN:\n" +
                "phone_number: " + e164phoneNumber + "\n" +
                "subject: " + subject + "\n" +
                "robocall: " + robocall + "\n" +
                "comment: " + comment + "\n" +
                "violation_time_ms: " + callDateTime + "\n" +
                "consumer_state: " + region + "\n" +
                "\nOUT:\n" + sResult + "\n\nDuration:\n" + durationMs + " ms"

            // callback běží na pomocném vlákně, dialog musí na UI
            activity.runOnUiThread {
                mtsGlobalAll.showMyAlertDialog(
                    activity,
                    sText,
                    "",
                    false,
                    0
                )
            }
        }
    }

    override fun getItemId(position: Int): Long {
        return currentList.getOrNull(position)?.getItemId()?.toLong() ?: RecyclerView.NO_ID
    }

    override fun getItemViewType(position: Int): Int {
        return when (currentList.getOrNull(position)) {
            is CallLogItem.Date -> VIEW_TYPE_DATE
            is RecentCall -> VIEW_TYPE_CALL
            else -> VIEW_TYPE_CALL // fallback
        }
    }

    override fun getSelectableItemCount() = currentList.filterIsInstance<RecentCall>().size

    override fun getIsItemSelectable(position: Int) = currentList.getOrNull(position) is RecentCall

    override fun getItemSelectionKey(position: Int) = currentList.getOrNull(position)?.getItemId()

    override fun getItemKeyPosition(key: Int) = currentList.indexOfFirst { it.getItemId() == key }

    override fun onActionModeCreated() { }

    override fun onActionModeDestroyed() {}




    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val viewHolder = when (viewType) {
            VIEW_TYPE_DATE -> RecentCallDateViewHolder(
                ItemRecentsDateBinding.inflate(layoutInflater, parent, false)
            )

            VIEW_TYPE_CALL -> RecentCallViewHolder(
                ItemRecentCallBinding.inflate(layoutInflater, parent, false)
            )


            else -> throw IllegalArgumentException("Unknown view type: $viewType")
        }

        return viewHolder
    }


    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.isNotEmpty()) {
            when (payloads.firstOrNull()) {

                PAYLOAD_DAY_CHANGE -> {
                    if (holder is RecentCallDateViewHolder) {
                        val item = currentList[position] as? CallLogItem.Date ?: return
                        holder.bind(item)
                    }
                    return
                }

                PAYLOAD_HIGHLIGHT -> {
                    if (holder is RecentCallViewHolder) {
                        holder.updateHighlight(textToHighlight)
                    }
                    return
                }
            }
        }

        onBindViewHolder(holder, position)
    }




    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = currentList[position]

        when (holder) {
            is RecentCallDateViewHolder ->
                holder.bind(item as CallLogItem.Date)

            is RecentCallViewHolder -> {
                holder.bind(item as RecentCall)

                if (compactMode) {
                    holder.binding.itemRecentsName.isVisible = false
                    holder.binding.itemRecentsImage.isVisible = false
                    holder.binding.itemRecentsLocation.isVisible = false
                }
            }
        }

        bindViewHolder(holder)
    }



    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        if (!activity.isDestroyed && !activity.isFinishing) {
            if (holder is RecentCallViewHolder) {
                Glide.with(activity).clear(holder.binding.itemRecentsImage)
            }
        }
    }

    fun initDrawables() {
        val theme = activity.theme
        missedCallColor = resources.getColor(R.color.color_missed_call, theme)

        val outgoingCallColor = resources.getColor(R.color.color_outgoing_call, theme)
        val incomingCallColor = resources.getColor(R.color.color_incoming_call, theme)
        outgoingCallIcon = resources.getColoredDrawableWithColor(R.drawable.ic_call_made_vector, outgoingCallColor)
        incomingCallIcon = resources.getColoredDrawableWithColor(R.drawable.ic_call_received_vector, incomingCallColor)
        incomingMissedCallIcon = resources.getColoredDrawableWithColor(R.drawable.ic_call_missed_vector, missedCallColor)
    }

    private fun callContact(useSimOne: Boolean) {
        val phoneNumber = getSelectedPhoneNumber() ?: return
        val name = getSelectedName() ?: return
        activity.let { act ->
            mtsGlobalAll.mtsCallRecentCall(act, getSelectedItems().first(), useSimOne)
        }
}

    fun updateTodayCode(now: LocalDate = LocalDate.now()) {
        val newToday = now.toDayCode()
        val newYesterday = now.minusDays(1).toDayCode()

        if (todayCode != newToday || yesterdayCode != newYesterday) {
            if (baseConfig.allowRecordCalls) RecorderLog.clear() //jednou za den vyčistit log z nahrávání hovorů
            todayCode = newToday
            yesterdayCode = newYesterday
            notifyItemRangeChanged(0, itemCount, PAYLOAD_DAY_CHANGE)
        }
    }

    private fun callContact() {
        val phoneNumber = getSelectedPhoneNumber() ?: return
        val name = getSelectedName() ?: return
        activity.let { act ->
            mtsGlobalAll.mtsCallRecentCall(act, getSelectedItems().first(), -2, false)
        }
    }
    private fun tryBlocking(items: List<RecentCall>) {
        if (items.isEmpty()) return
        applyBlocking(items, true)
    }

    private fun tryUnblocking(items: List<RecentCall>) {
        if (items.isEmpty()) return
        applyBlocking(items, false)
    }

    private fun tryBlocking() = applyBlocking(getSelectedItems(), block = true)
    private fun tryUnblocking() = applyBlocking(getSelectedItems(), block = false)

    // pro blokování záměrně nejdřív SIM (jako u příchozího hovoru), ne recentsRegion()
    private fun blockingRegion(call: RecentCall): String {
        val slot = mtsGlobalAll.iActiveSimSlotID.indexOf(call.simID)
        return normalizeRegionOrNull(mtsGlobalAll.sActiveSimSlotCountry.getOrNull(slot))
            ?: normalizeRegionOrNull(call.region)
            ?: appLocaleCountryISO
    }

    private fun applyBlocking(items: List<RecentCall>, block: Boolean) {
        val distinctItems = items
            .filter { it.phoneNumber.isNotBlank() }
            .distinctBy { normalizeDigitsOnly(it.phoneNumber) }
        if (distinctItems.isEmpty()) return

        val numbers = distinctItems.joinToString(", ") { it.phoneNumber }
        val baseString = resources.getString(if (block) R.string.block_confirmation else R.string.unblock_confirmation)
        val question = baseString.formatWithBold(numbers)

        ConfirmationDialog(activity, question) {
            ensureBackgroundThread {
                val ok = ArrayList<String>()
                val failed = ArrayList<String>()

                distinctItems
                    .map { item ->
                        val source = item.normalizedPhoneNumber.ifBlank { item.phoneNumber }
                        item.phoneNumber to toE164OrNull(source, blockingRegion(item), appLocaleCountryISO)
                    }
                    // totéž číslo zapsané národně i s předvolbou se zpracuje jen jednou
                    .distinctBy { (number, e164) -> e164 ?: number }
                    .forEach { (number, e164) ->
                        val success = when {
                            e164 == null -> false // nelze převést, o blokaci se ani nepokoušíme
                            block -> activity.addBlockedNumber(e164, false)
                            else -> activity.deleteBlockedNumber(e164)
                        }
                        if (success) ok.add(number) else failed.add(number)
                    }

                activity.runOnUiThread {
                    finishActMode()
                    showResult(ok, failed, block)
                }
            }
        }
    }
    private fun showResult(ok: List<String>, failed: List<String>, block: Boolean) {
        // přesně jedno číslo -> klasický toast jako u kontaktů
        if ((ok.size + failed.size == 1) || (failed.isEmpty())) {
            activity.toast(
                when {
                    block && failed.isEmpty() -> R.string.block_number_success
                    block -> R.string.block_number_fail
                    failed.isEmpty() -> R.string.unblock_number_success
                    else -> R.string.unblock_number_fail
                }
            )
            return
        }

        // více čísel -> seznam povedených, pod ním seznam chybných, zobrazeno jako alert
        val message = buildString {
            if (ok.isNotEmpty()) {
                appendLine(activity.getString(if (block) R.string.numbers_blocked_ok else R.string.numbers_unblocked_ok))
                ok.forEach { appendLine(it) }
            }
            if (failed.isNotEmpty()) {
                if (ok.isNotEmpty()) appendLine()
                appendLine(activity.getString(if (block) R.string.numbers_block_failed else R.string.numbers_unblock_failed))
                failed.forEach { appendLine(it) }
            }
        }.trimEnd()

        mtsGlobalAll.showMyAlertDialog(
            activity,
            message,
            "⚠",
            false,
            0
        )
    }

    private fun askConfirmRemove() = askConfirmRemove(getSelectedItems())

    private fun askConfirmRemove(items: List<RecentCall>) {
        if (items.isEmpty()) return

        val question = if (items.size == 1) {
            val call = items.first()
            val label = call.name.ifBlank { call.phoneNumber }
            val groupSuffix = call.groupedCalls?.let { " (${it.size})" } ?: ""
            activity.getString(R.string.remove_confirmation_single)
                .formatWithBold(label + groupSuffix)
        } else {
            activity.getString(R.string.remove_confirmation)
        }

        ConfirmationDialog(activity, question) {
            activity.handlePermission(PERMISSION_WRITE_CALL_LOG) {
                removeRecents(items)
            }
        }
    }

    private fun removeRecents(callsToRemove: List<RecentCall>) {
        if (callsToRemove.isEmpty()) return

        val idsToRemove = HashSet<Int>()
        callsToRemove.forEach { call ->
            idsToRemove.add(call.id)
            call.groupedCalls?.forEach { grouped -> idsToRemove.add(grouped.id) }
        }

        val newList = currentList.filterNot { item ->
            item is RecentCall && idsToRemove.contains(item.id)
        }

        finishActMode()

        RecentsQueryLimits.recentcount -= idsToRemove.size

        RecentsHelper(activity).removeRecentCalls(idsToRemove.toList()) {
            activity.runOnUiThread {
                submitList(newList)
                itemDelete(callsToRemove)
            }
        }
    }


    private fun addNumberToContact() {
        val phoneNumber = getSelectedPhoneNumber() ?: return

        Intent(Intent.ACTION_INSERT_OR_EDIT).apply {
            type = "vnd.android.cursor.item/contact"
            putExtra(KEY_PHONE, phoneNumber)
            addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY)
            addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)

            activity.launchActivityIntent(this)
        }
    }


    private fun sendSMS() {
        val numbers = getSelectedItems().map { normalizeDigitsOnly(it.phoneNumber) }
        val recipient = TextUtils.join(";", numbers)
        if (numbers.toString().isNotBlank()) activity.launchSendSMSIntent(recipient)
    }


    private fun showCallDetails() {
        val recentCall = getSelectedItems().firstOrNull() ?: return
        showCallDetails2(recentCall)
    }

    private fun showCallDetails2(call: RecentCall) {
        val grouped = call.groupedCalls
        val callOne: MutableList<RecentCall> = mutableListOf(call)

        if (grouped == null || grouped.size <= 1) {
            ShowGroupedCallsDialog(activity,callOne)
        } else {
            ShowGroupedCallsDialog(activity, grouped)
        }
    }


    private fun copyNumber() {
        val selectedItems = getSelectedItems()
        if (selectedItems.isEmpty()) {
            return
        }

        val numbers = selectedItems
            .mapNotNull { it.phoneNumber.takeIf(String::isNotEmpty) }
            .joinToString("\n")

        if (numbers.isEmpty()) {
            return
        }

        activity.copyToClipboard(numbers)
        //finishActMode()
    }

    private fun launchContactDetailsIntent(recent: RecentCall?) {
        if (recent != null) {
            baseConfig.launchContactDetailsCount++
            activity.startContactDetailsIntentY(recent)
        }
    }
    @SuppressLint("NotifyDataSetChanged")
    fun updateItems(
        newItems: List<CallLogItem>,
        highlightText: String? = null,
        bForce: Boolean = false,
        onCommitted: (() -> Unit)? = null
    ) {

        val newHighlight = highlightText ?: this.textToHighlight

        val highlightChanged = if (bForce) true
                               else newHighlight != this.textToHighlight
        this.textToHighlight = newHighlight

        rebuildSmsRecordMap(newItems)

        // Action mode zavíráme JEN pokud by po refreshi dat byl výběr neplatný –
        // tzn. některá z vybraných položek v nových datech už vůbec neexistuje.
        if (actModeCallback.isSelectable && selectedKeys.isNotEmpty()) {
            val newIds = newItems.mapNotNullTo(HashSet()) { it.getItemId() }
            val anySelectedItemMissing = selectedKeys.any { it !in newIds }
            if (anySelectedItemMissing) {
                finishActMode()
            }
        }

        // Vždy provedeme submitList – DiffUtil si ohlídá změny
        submitList(newItems) {
            // Pokud se změnil highlight, musíme rebindnout položky
            if (highlightChanged) {
                recyclerView.post {
                    // jistota, že všechny položky znovu zavolají onBindViewHolder
                    notifyItemRangeChanged(0, itemCount, PAYLOAD_HIGHLIGHT)
                }
            }
            onCommitted?.invoke()
        }
    }


    private fun getSelectedItems() = currentList.filterIsInstance<RecentCall>()
        .filter { selectedKeys.contains(it.getItemId()) }

    private fun getSelectedPhoneNumber() = getSelectedItems().firstOrNull()?.phoneNumber

    private fun getSelectedName() = getSelectedItems().firstOrNull()?.name

    private fun showPopupMenu(view: View, call: RecentCall) {
        finishActMode()
        val theme = activity.getPopupMenuTheme()
        val contextTheme = ContextThemeWrapper(activity, theme)
        val contact = CacheContacts.findContactByCall(call)
        // pro blokování záměrně nejdřív SIM !!!, née recentsRegion()
        val region = blockingRegion(call)
        val isBlocked = activity.isNumberBlocked(call.normalizedPhoneNumber.ifBlank { call.phoneNumber }, region = region, includeNegativeRules = false)
        val isEnabledForReport = DebugFlag.isDebugMode() || call.type == Calls.INCOMING_TYPE || call.type == Calls.REJECTED_TYPE || call.type == Calls.BLOCKED_TYPE


        PopupMenu(contextTheme, view, Gravity.END).apply {
            inflate(R.menu.menu_recent_item_options)
            menu.apply {
                //val areMultipleSIMsAvailable = activity.areMultipleSIMsAvailable()
                findItem(R.id.cab_call).isVisible = false //!areMultipleSIMsAvailable && !call.isUnknownNumber
                findItem(R.id.cab_show_call_details).isVisible = true
                findItem(R.id.cab_view_recents).isVisible = true
                findItem(R.id.cab_call_sim_1).isVisible = false //areMultipleSIMsAvailable && !call.isUnknownNumber
                findItem(R.id.cab_call_sim_2).isVisible = false //areMultipleSIMsAvailable && !call.isUnknownNumber
                findItem(R.id.cab_send_sms).isVisible = !call.isUnknownNumber
                findItem(R.id.cab_view_details).isVisible = contact != null && !call.isUnknownNumber
                findItem(R.id.cab_view_notes).isVisible = contact != null && !call.isUnknownNumber
                findItem(R.id.cab_add_number).isVisible = contact == null && !call.isUnknownNumber //getRecentCallValues(activity, call, true)
                findItem(R.id.cab_copy_number).isVisible = !call.isUnknownNumber
                findItem(R.id.cab_block_number).isVisible = isNougatPlus() && !call.isUnknownNumber && !isBlocked
                findItem(R.id.cab_unblock_number).isVisible = isNougatPlus() && !call.isUnknownNumber && isBlocked
                findItem(R.id.cab_check_spam).isVisible = bSpamChecking && DebugFlag.isDebugMode()
                findItem(R.id.cab_report_spam).isVisible = isEnabledForReport && bSpamChecking && !call.isUnknownNumber && contact == null
                findItem(R.id.cab_remove_default_sim).isVisible = false //(activity.config.getCustomSIM(selectedNumber) ?: "") != "" && !call.isUnknownNumber
            }

            val colorizerEnabled = activity.baseConfig.usePopupMenuColorizer && !activity.isDynamicTheme()

            if (colorizerEnabled) {
                PopupMenuColorizer.colorizeTitles(menu, activity.baseConfig.popupMenuTextColor)
            }


            setOnMenuItemClickListener { item ->
                val callId = call.id
                when (item.itemId) {
                    R.id.cab_call -> {
                        executeItemMenuOperation(callId) {
                            callContact()
                        }
                    }

                    R.id.cab_call_sim_1 -> {
                        executeItemMenuOperation(callId) {
                            callContact(true)
                        }
                    }

                    R.id.cab_call_sim_2 -> {
                        executeItemMenuOperation(callId) {
                            callContact(false)
                        }
                    }

                    R.id.cab_send_sms -> {
                        executeItemMenuOperation(callId) {
                            sendSMS()
                        }
                    }

                    R.id.cab_view_details -> {
                        executeItemMenuOperation(callId) {
                            launchContactDetailsIntent(call)
                        }
                    }

                    R.id.cab_view_recents -> {
                        executeItemMenuOperation(callId) {
                            viewContactRecentCalls(contact, call)
                        }
                    }

                    R.id.cab_add_number -> {
                        executeItemMenuOperation(callId) {
                            addNumberToContact()
                        }
                    }

                    R.id.cab_show_call_details -> {
                        executeItemMenuOperation(callId) {
                            showCallDetails()
                        }
                    }

                    R.id.cab_view_notes -> {
                        executeItemMenuOperation(callId) {
                            viewNoteForContact(call)
                        }
                    }
                    R.id.cab_block_number -> tryBlocking(listOf(call))

                    R.id.cab_unblock_number -> tryUnblocking(listOf(call))

                    R.id.cab_remove -> askConfirmRemove(listOf(call))

                    R.id.cab_copy_number -> {
                        executeItemMenuOperation(callId) {
                            copyNumber()
                        }
                    }

                    R.id.cab_check_spam -> {
                        executeItemMenuOperation(callId) {
                            checkForSpam()
                        }
                    }

                    R.id.cab_report_spam -> {
                        executeItemMenuOperation(callId) {
                            reportSpam()
                        }
                    }

             //MTSXX       R.id.cab_remove_default_sim -> {
             //           executeItemMenuOperation(callId) {
             //               removeDefaultSIM()
             //           }
             //       }
                }
                true
            }
            show()
            if (colorizerEnabled) {
                PopupMenuColorizer.applyBackground(DebugFlag.isDebugMode(),this, activity, activity.baseConfig.popupMenuBackgroundColor)
            }
        }
    }

    private fun executeItemMenuOperation(callId: Int, callback: () -> Unit) {
        selectedKeys.clear()
        selectedKeys.add(callId)
        try {
            callback()
        } finally {
            selectedKeys.clear()
        }
    }


    private inner class RecentCallViewHolder(
        val binding: ItemRecentCallBinding
    ) : ViewHolder(binding.root) {

        private val ctx = binding.root.context
        private val res = ctx.resources
        // Pomocné
        private val contactsHelper = SimpleContactsHelper(ctx)


        // SIM Caching
        private val simDrawable1 =
            AppCompatResources.getDrawable(ctx, R.drawable.ic_sim1)?.mutate()
        private val simDrawable2 =
            AppCompatResources.getDrawable(ctx, R.drawable.ic_sim2)?.mutate()

        private var lastSimId = Int.MIN_VALUE
        private var lastSimColor = Int.MIN_VALUE

        private val iconIncoming = incomingCallIcon.mutate()
        private val iconOutgoing = outgoingCallIcon.mutate()
        private val iconMissed = incomingMissedCallIcon.mutate()


        private fun buildHighlightedName(
            call: RecentCall,
            highlight: String,
            primaryColor: Int
        ): CharSequence {

            //ve vyhledávacím poli je číslo ?
            val isNumberInHighlight = normalizeDigitsOnly(highlight).isNotBlank()
            val rawName = call.name
            //tento call nemá kontakt, takže v call.name je jen číslo
            val isNoContactCall = rawName == call.phoneNumber || rawName == call.specificNumber

            val rawCountry = recentsRegion(call.region, call.simID, appLocaleCountryISO)

            var baseText = if (isNumberInHighlight && isNoContactCall) normalizeDigitsOnly(rawName) //neřešíme formátovaní a zachováváme pouze čísla aby se nám správně highlightoval text
                           else if (isNoContactCall && formatPhoneNumbers) numberForRecents(rawName, format = true, rawCountry)
                           else rawName

            // specificType JE součást baseTextu → patří do highlightu, ale stejně se v něm nevyhledává... viz applysearch() ve fragmentu
            if (call.specificType.isNotBlank()) {
                baseText += " - ${call.specificType}"
            }

            val builder = SpannableStringBuilder()

            // normalizace jen když se opravdu hledá
            val normalizedHighlight = if (highlight.isEmpty()) "" else highlight.normalizeString()

            if (normalizedHighlight.isNotEmpty() &&
                baseText.normalizeString().contains(normalizedHighlight, ignoreCase = true)
            ) {
                builder.append(baseText.highlightTextPart(highlight, primaryColor)
                )
            } else {
                builder.append(baseText)
            }

            // suffix AŽ PO highlightu
            call.groupedCalls?.let {
                builder.append(" (${it.size})")
            }

            return builder
        }


        fun updateHighlight(highlight: String) {
            val pos = bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return

            val call = currentList[pos] as? RecentCall ?: return

            binding.itemRecentsName.text = buildHighlightedName(
                call = call,
                highlight = highlight,
                primaryColor = properPrimaryColor
            )
        }

        fun bind(call: RecentCall) = bindView(
            item = call,
            allowSingleClick = true,
            allowLongClick = !compactMode && !call.isUnknownNumber
        ) { _, _ ->

            val currentFontSize = fontSize
            val smallTextSize = currentFontSize * 0.8f
            val primaryColor = properPrimaryColor
            val missedColor = missedCallColor
            val textColorInt = textColor
            val secondaryColorInt = secondaryTextColor
            val iconSizePx = iconSizePx

            binding.apply {
                root.setupViewBackground(activity)

                val isSelected = selectedKeys.contains(call.id)
                itemRecentsHolder.isSelected = isSelected

                val iCallType = call.type

                itemRecentsName.apply {
                    text = buildHighlightedName(
                        call = call,
                        highlight = textToHighlight,
                        primaryColor = primaryColor
                    )
                    setTextColor(textColorInt)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, currentFontSize)

                    // Seskupené hovory mající (N), budou mít ... u dlouhých názvů uprostřed, aby bylo vidět počet těch hovorů !
                    ellipsize = if (call.groupedCalls != null) TextUtils.TruncateAt.MIDDLE
                                else TextUtils.TruncateAt.END
                }

                val isMissed = iCallType == Calls.MISSED_TYPE

                itemRecentsDateTime.apply {
                    text = call.startTS.formatTime(activity)
                    setTextColor(if (isMissed) missedColor else secondaryColorInt)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, smallTextSize)
                }


                val shouldShowDuration =
                    iCallType != Calls.REJECTED_TYPE &&
                        call.duration > 0          // MISSED teď taky: duration = doba vyzvánění

                itemRecentsDateTimeDurationSeparator.apply {
                    beVisibleIf(shouldShowDuration)
                    text = "•"
                    setTextColor(if (isMissed) missedColor else textColorInt)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, smallTextSize)
                }

                itemRecentsDuration.apply {
                    beVisibleIf(shouldShowDuration)
                    val formatted = context.formatSecondsToShortTimeString(call.duration)
                    text = if (isMissed) context.getString(R.string.ring_duration, formatted) else formatted
                    alpha = if (isMissed) 1f else 0.6f
                    setTextColor(if (isMissed) missedColor else textColorInt)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, smallTextSize)
                    if (!showOverflowMenu) {
                        setPadding(0, 0, durationPadding, 0)
                    }
                }

                if (iCallType == 6) {
                    itemRecentsDateTimeDurationSeparator.apply {
                        beVisibleIf(true)
                        text = blockedtext
                        setTextColor(textColorInt)
                        setTextSize(TypedValue.COMPLEX_UNIT_PX, smallTextSize)
                    }
                }
                itemRecentsLocation
                    .apply {
                        val location = getFlagForRecents(
                            number = call.phoneNumber,
                            region = recentsRegion(call.region, call.simID, appLocaleCountryISO),
                            normalized = call.normalizedPhoneNumber,
                            homeRegion = recentsHomeRegion(call.simID, appLocaleCountryISO)
                        )

                    text = location
                    beVisibleIf(location.isNotBlank())
                    setTextColor(textColorInt)
//                    alpha = 0.85f
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, smallTextSize)
                }

                val hasSim = areMultipleSIMsAvailable && call.simID != -1
                itemRecentsSimImage.beVisibleIf(hasSim)

                if (hasSim) {
                    if (call.simID != lastSimId || call.simColor != lastSimColor) {
                        updateSimUI(call)
                        lastSimId = call.simID
                        lastSimColor = call.simColor
                    }
                } else {
                    itemRecentsSimId.beGone()
                    // při příštím zobrazení SIM se musí překreslit
                    lastSimId = Int.MIN_VALUE
                    lastSimColor = Int.MIN_VALUE
                }

                //musíme ho nastavit a poslat už tady, protože je průhledný a první vykreslení by měl jako getContactLetterIcon pozadí
                val placeholderImage =
                    if (DebugFlag.isEasterEggMode()) ContextCompat.getDrawable(activity.baseContext,  R.drawable.karlavatar)
                    else if (call.isUnknownNumber) ContextCompat.getDrawable(activity.baseContext,  R.drawable.anonymousavatar)
                    else null

                contactsHelper.loadContactImage(call.photoUri, itemRecentsImage, call.name, placeholderImage, call.isUnknownNumber)

                if (profileIconClick != null) {
                    itemRecentsImage.setBackgroundResource(R.drawable.selector_clickable_circle)
                    itemRecentsImage.setOnClickListener {
                        if (!actModeCallback.isSelectable) {
                            showCallDetails2(call)
                        } else viewClicked(call)
                    }
                    itemRecentsImage.setOnLongClickListener {
                        viewLongClicked()
                        true
                    }
                }

                itemRecentsImage.layoutParams?.let { lp ->
                    if (lp.width != iconSizePx || lp.height != iconSizePx) {
                        lp.width = iconSizePx
                        lp.height = iconSizePx
                        itemRecentsImage.layoutParams = lp
                    }
                }

                val icon = when (iCallType) {
                    Calls.OUTGOING_TYPE -> iconOutgoing
                    Calls.MISSED_TYPE -> iconMissed
                    else -> iconIncoming
                }
                itemRecentsType.setImageDrawable(icon)

                overflowMenuIcon.beVisibleIf(showOverflowMenu)
                overflowMenuIcon.drawable?.mutate()?.setTint(textColor)
                overflowMenuIcon.setOnClickListener {
                    showPopupMenu(overflowMenuAnchor, call)
                }
                // SMS ikonka
                val smsRecord = smsRecordByCallId[call.id]

                itemRecentsSmsIcon.apply {
                    if (smsRecord != null) {
                        isVisible = true
                      //  applyColorFilter(secondaryColorInt)
                        setOnClickListener { context.toast(smsRecord.message)}
                    } else {
                        isVisible = false
                        setOnClickListener(null)
                    }
                }

            }

        }

        private fun updateSimUI(call: RecentCall) {
            val usableDrawable = when (call.simID) {
                1 -> simDrawable1
                2 -> simDrawable2
                else -> null
            }

            binding.itemRecentsSimImage.alpha = 1f
            if (usableDrawable != null) {
                val fixedColor = call.simColor or 0xFF000000.toInt()
                usableDrawable.mutate().setTintMode(PorterDuff.Mode.SRC_IN)
                usableDrawable.setTint(fixedColor)
                binding.itemRecentsSimImage.setImageDrawable(usableDrawable)
                // číslo už je součástí vektoru
                binding.itemRecentsSimId.beGone()
            } else {
                // fallback: obecná ikona bez čísla, číslo se doplní ručně
                binding.itemRecentsSimImage.applyColorFilter(call.simColor)
                binding.itemRecentsSimId.apply {
                    beVisible()
                    setTextColor(call.simColor.getContrastColor())
                    text = call.simID.toString()
                }
            }
        }
    }


    private fun rebuildSmsRecordMap(items: List<CallLogItem>) {
        val all = SmsHistoryManager.getAll(activity)
        if (all.isEmpty()) { smsRecordByCallId = HashMap(); return }

        val byNumber = HashMap<String, MutableList<SentSmsRecord>>()
        all.forEach { byNumber.getOrPut(normalizeDigitsOnly(it.phoneNumber)) { mutableListOf() }.add(it) }

        val result = HashMap<Int, SentSmsRecord>()
        for (item in items) {
            if (item !is RecentCall) continue
            if (item.type != Calls.INCOMING_TYPE && item.type != Calls.REJECTED_TYPE) continue
            val list = byNumber[normalizeDigitsOnly(item.phoneNumber)] ?: continue
            val match = list.firstOrNull { abs(it.timestamp - item.startTS) <= 30_000L } ?: continue
            result[item.id] = match
            list.remove(match)
        }
        smsRecordByCallId = result
    }

    private inner class RecentCallDateViewHolder(
        val binding: ItemRecentsDateBinding
    ) : ViewHolder(binding.root) {

        fun bind(date: CallLogItem.Date) {
            binding.dateTextView.apply {
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize * 0.76f)

                val itemDay = Instant.ofEpochMilli(date.timestamp)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate()
                    .toDayCode()

                    text = when (itemDay) {
                    todayCode -> activity.getString(R.string.today)
                    yesterdayCode -> activity.getString(R.string.yesterday)

                    else ->
                        date.timestamp.formatDateOrTime(
                            context = activity,
                            hideTimeOnOtherDays = true,
                            showCurrentYear = false,
                            hideTodaysDate = true,
                            showDayIfUserWant = true
                        )
                }
            }
        }
    }
}

class RecentCallsDiffCallback : DiffUtil.ItemCallback<CallLogItem>() {

    override fun areItemsTheSame(oldItem: CallLogItem, newItem: CallLogItem) = oldItem.getItemId() == newItem.getItemId()

    override fun areContentsTheSame(oldItem: CallLogItem, newItem: CallLogItem): Boolean {
        return when {
            RecentsQueryLimits.getPreviewState() -> false
            oldItem is CallLogItem.Date && newItem is CallLogItem.Date -> oldItem.timestamp == newItem.timestamp && oldItem.dayCode == newItem.dayCode
            oldItem is RecentCall && newItem is RecentCall -> {
                oldItem.phoneNumber == newItem.phoneNumber &&
                        oldItem.name == newItem.name &&
                        oldItem.photoUri == newItem.photoUri &&
                        oldItem.startTS == newItem.startTS &&
                        oldItem.duration == newItem.duration &&
                        oldItem.type == newItem.type &&
                        oldItem.simID == newItem.simID &&
                        oldItem.simColor == newItem.simColor &&
                        oldItem.specificNumber == newItem.specificNumber &&
                        oldItem.specificType == newItem.specificType &&
                        oldItem.isUnknownNumber == newItem.isUnknownNumber &&
                        oldItem.groupedCalls?.size == newItem.groupedCalls?.size
            }
            else -> false
        }
    }
}
