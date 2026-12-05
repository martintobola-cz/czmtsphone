package cz.mts.phone.adapters

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.graphics.drawable.Icon
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import android.widget.ImageView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import com.bumptech.glide.Glide
import cz.mts.base.adapters.MyRecyclerViewAdapter
import cz.mts.base.databinding.ItemContactWithoutNumberBinding
import cz.mts.base.databinding.ItemContactWithoutNumberGridBinding
import cz.mts.base.dialogs.ConfirmationDialog
import cz.mts.base.extensions.*
import cz.mts.base.helpers.*
import cz.mts.base.helpers.PhoneNumberHelper.numberForRecents
import cz.mts.base.helpers.PopupMenuColorizer.setOneTitleColor
import cz.mts.base.interfaces.ItemMoveCallback
import cz.mts.base.interfaces.ItemTouchHelperContract
import cz.mts.base.interfaces.StartReorderDragListener
import cz.mts.base.models.contacts.Contact
import cz.mts.base.views.MyRecyclerView
import cz.mts.phone.R
import cz.mts.phone.activities.MainActivity
import cz.mts.phone.activities.SimpleActivity
import cz.mts.phone.activities.mtsGlobalAll
import cz.mts.phone.dialogs.ContactNotesDialog
import cz.mts.phone.dialogs.SelectPhoneNumberDialog
import cz.mts.phone.dialogs.SelectSendTargetDialog
import cz.mts.phone.extensions.areMultipleSIMsAvailable
import cz.mts.phone.extensions.shortcutManager
import cz.mts.phone.extensions.startContactDetailsIntentID
import cz.mts.phone.helpers.CacheContacts
import cz.mts.phone.helpers.RecentsQueryLimits
import cz.mts.phone.interfaces.RefreshItemsListener
import cz.mts.phone.models.PhonePickerItem
import cz.mts.phone.models.PhoneTypeUi
import cz.mts.phone.models.SendTarget
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import cz.mts.base.extensions.baseConfig as config

class ContactsAdapter(
    activity: SimpleActivity,
    var contacts: MutableList<Contact>,
    recyclerView: MyRecyclerView,
    highlightText: String = "",
    private var refreshItemsListener: RefreshItemsListener? = null,
    var viewType: Int = VIEW_TYPE_LIST,
    private val showDeleteButton: Boolean = true,
    private val enableDrag: Boolean = false,
    private val allowLongClick: Boolean = true,
    itemClick: (Any) -> Unit,
    val profileIconClick: ((Any) -> Unit)? = null,
    private var t9Highlights: Map<Pair<String, Int>, NameHighlight>? = null
) : MyRecyclerViewAdapter(activity, recyclerView, itemClick),
    ItemTouchHelperContract, MyRecyclerView.MyZoomListener {

    data class NameHighlight(val name: String, val ranges: List<IntRange>)

    private var textToHighlight = highlightText
    var fontSize: Float = activity.getTextSize()
    private var touchHelper: ItemTouchHelper? = null
    private var startReorderDragListener: StartReorderDragListener? = null
    var onDragEndListener: (() -> Unit)? = null
    var onSpanCountListener: (Int) -> Unit = {}

    init {
        setupDragListener(true)

        if (recyclerView.layoutManager is GridLayoutManager) {
            setupZoomListener(this)
        }

        if (enableDrag) {
            touchHelper = ItemTouchHelper(ItemMoveCallback(this))
            touchHelper!!.attachToRecyclerView(recyclerView)

            startReorderDragListener = object : StartReorderDragListener {
                override fun requestDrag(viewHolder: RecyclerView.ViewHolder) {
                    touchHelper?.startDrag(viewHolder)
                }
            }
        }
    }

    override fun getActionMenuId() = R.menu.cab_contacts

    override fun prepareActionMode(menu: Menu) {
        val hasMultipleSIMs = activity.areMultipleSIMsAvailable()
        val isOneItemSelected = isOneItemSelected()
        // val selectedNumber = getSelectedPhoneNumber().orEmpty()
        val showBlockUnblock = isOneItemSelected && isNougatPlus()
        val colorizerEnabled = activity.config.usePopupMenuColorizer && !activity.isDynamicTheme()


        menu.apply {
            findItem(R.id.cab_call_sim_1).isVisible = hasMultipleSIMs && isOneItemSelected
            findItem(R.id.cab_call_sim_2).isVisible = hasMultipleSIMs && isOneItemSelected
            findItem(R.id.cab_remove_default_sim).isVisible = false //isOneItemSelected && (activity.config.getCustomSIM(selectedNumber) ?: "") != ""
            findItem(R.id.cab_delete).isVisible = showDeleteButton
            findItem(R.id.cab_create_shortcut).isVisible = isOneItemSelected && isOreoPlus()
            findItem(R.id.cab_view_details).isVisible = isOneItemSelected
            findItem(R.id.cab_view_notes).isVisible = isOneItemSelected
            findItem(R.id.cab_view_recents).isVisible = isOneItemSelected
            findItem(R.id.cab_block_unblock_contact).isVisible = showBlockUnblock
            findItem(R.id.cab_copy_number).isVisible = true
            if (showBlockUnblock)
                getCabBlockContactTitle {
                        title -> findItem(R.id.cab_block_unblock_contact).setOneTitleColor(
                    title,
                    if (colorizerEnabled) activity.config.popupMenuTextColor else null
                )
                }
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
            R.id.cab_block_unblock_contact -> tryBlockingUnblocking()
            R.id.cab_call_sim_1 -> callContact(true)
            R.id.cab_call_sim_2 -> callContact(false)
            //  R.id.cab_remove_default_sim -> removeDefaultSIM()
            R.id.cab_delete -> askConfirmDelete()
            R.id.cab_send_sms -> sendSMSorEmail()
            R.id.cab_view_details -> viewContactDetails()
            R.id.cab_create_shortcut -> createShortcut()
            R.id.cab_view_recents -> viewContactRecentCalls()
//            R.id.cab_select_all -> toggleSelectAll()
            R.id.cab_view_notes -> viewNoteForContact()
            R.id.cab_copy_number -> copyNumber()
        }
    }

    override fun getSelectableItemCount() = contacts.size

    override fun getIsItemSelectable(position: Int) = true

    override fun allowHorizontalDragReorder() = viewType == VIEW_TYPE_GRID

    override fun getItemSelectionKey(position: Int) = contacts.getOrNull(position)?.rawId

    override fun getItemKeyPosition(key: Int) = contacts.indexOfFirst { it.rawId == key }

    @SuppressLint("NotifyDataSetChanged")
    override fun onActionModeCreated() {
        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    override fun onActionModeDestroyed() {
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = Binding.getByItemViewType(viewType).inflate(layoutInflater, parent, false)
        return createViewHolder(binding.root)
    }

    override fun getItemViewType(position: Int): Int {
        return viewType
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val contact = contacts[position]
        holder.bindView(contact, true, allowLongClick) { itemView, _ ->
            val viewType = getItemViewType(position)
            setupView(Binding.getByItemViewType(viewType).bind(itemView), contact, holder)
        }
        bindViewHolder(holder)
    }

    override fun getItemCount() = contacts.size

    private fun getCabBlockContactTitle(callback: (String) -> Unit) {
        val contact = getSelectedItems().firstOrNull() ?: return callback("")
        activity.isContactBlocked(contact) { blocked ->
            callback(activity.getString(if (blocked) R.string.unblock_contact else R.string.block_contact))
        }
    }

    private fun copyNumber() {
        val selectedItems = getSelectedItems()
        if (selectedItems.isEmpty()) {
            return
        }

        val formatPhoneNumbers = activity.config.formatPhoneNumbers

        val numbers = selectedItems.joinToString("\n\n") { contact ->
            val header = contact.getNameToDisplay()

            val phoneLines = contact.phoneNumbers.joinToString("\n") { phone ->
                val formatted = numberForRecents(phone.value, formatPhoneNumbers)
                val label = activity.getPhoneNumberTypeText(phone.type, phone.label).lowercase()
                "$formatted ($label)"
            }

            if (phoneLines.isBlank()) header else "$header\n$phoneLines"
        }

        activity.copyToClipboard(numbers)
        //finishActMode()
    }

    private fun tryBlockingUnblocking() {
        val contact = getSelectedItems().firstOrNull() ?: return

        activity.isContactBlocked(contact) { blocked ->
            if (blocked) {
                val contactUnblocked = activity.unblockContact(contact)
                activity.toast(if (contactUnblocked) R.string.unblock_contact_success else R.string.unblock_contact_fail)
                finishActMode()
            } else {
                askConfirmBlock(contact) { contactBlocked ->
                    activity.toast(if (contactBlocked) R.string.block_contact_success else R.string.block_contact_fail)
                    finishActMode()
                }
            }
        }
    }

    private fun askConfirmBlock(contact: Contact, callback: (Boolean) -> Unit) {
        val baseString = resources.getString(R.string.block_confirmation)
        val question = baseString.formatWithBold(contact.getNameToDisplay())

        ConfirmationDialog(activity, question) {
            val contactBlocked = activity.blockContact(contact)
            callback(contactBlocked)
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateItems(
        newItems: List<Contact>, highlightText: String = "",
        t9Highlights: Map<Pair<String, Int>, NameHighlight>? = null
    ) {
        val itemsChanged = newItems != contacts
        val highlightChanged = textToHighlight != highlightText || this.t9Highlights != t9Highlights
        if (itemsChanged) contacts = ArrayList(newItems)
        textToHighlight = highlightText
        this.t9Highlights = t9Highlights
        if (itemsChanged || highlightChanged) notifyDataSetChanged()
        if (itemsChanged) finishActMode()
    }

    @SuppressLint("MissingPermission")
    private fun callContact(useSimOne: Boolean) {
        val selContact = getSelectedContact() ?: return
        mtsGlobalAll.showNumberPickerDialog(activity, selContact, useSimOne)
    }

//    private fun removeDefaultSIM() {
//        val phoneNumber = getSelectedPhoneNumber() ?: return
//        activity.config.removeCustomSIM(phoneNumber)
//        finishActMode()
//    }

    private fun sendSMSorEmail() {
        resolveSmsRecipients(
            contacts = getSelectedItems(),
            showPicker = { items, onConfirm -> SelectSendTargetDialog(activity, items, onConfirm) },
            onResolved = { target ->
                when (target) {
                    is SendTarget.Numbers ->
                        activity.launchSendSMSIntent(TextUtils.join(";", target.numbers))
                    is SendTarget.EmailAddress ->
                        sendEmail(target.address)
                }
            }
        )
    }

    private fun sendEmail(email: String) {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", email, null))
        try {
            activity.startActivity(intent)
        } catch (e: Exception) {
            activity.toast(e.message.toString())
        }
    }

    private fun emailTypeText(type: Int, label: String): String = when (type) {
        CommonDataKinds.Email.TYPE_HOME -> activity.getString(cz.mts.base.R.string.home)
        CommonDataKinds.Email.TYPE_WORK -> activity.getString(cz.mts.base.R.string.work)
        CommonDataKinds.Email.TYPE_MOBILE -> activity.getString(cz.mts.base.R.string.mobile)
        CommonDataKinds.Email.TYPE_CUSTOM -> label.ifEmpty { activity.getString(cz.mts.base.R.string.custom) }
        else -> activity.getString(cz.mts.base.R.string.other)
    }



    fun resolveSmsRecipients(
        contacts: List<Contact>,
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
            var primaryAlreadyUsed = false

            numbers.forEach { phone ->
                val isSelected = when {
                    numbers.size == 1 -> true
                    phone.isPrimary && !primaryAlreadyUsed -> {
                        primaryAlreadyUsed = true
                        true
                    }
                    else -> false
                }

                pickerItems += PhonePickerItem.Number(
                    contactId = contact.id,
                    contactName = contact.getNameToDisplay(),
                    phone = phone,
                    type = PhoneTypeUi(
                        rawType = phone.type,
                        label = " - " + activity.getPhoneNumberTypeText(phone.type, phone.label)
                    ),
                    isSelected = isSelected
                )
            }

            // e-maily jako další možnosti; předvybraný je jen, když kontakt nemá žádné číslo
            emails.forEach { mail ->
                pickerItems += PhonePickerItem.Email(
                    contactId = contact.id,
                    contactName = contact.getNameToDisplay(),
                    address = mail.value.trim(),
                    typeLabel = emailTypeText(mail.type, mail.label),
                    isSelected = numbers.isEmpty() && emails.size == 1
                )
            }
        }

        showPicker(pickerItems, onResolved)
    }

    private fun viewContactDetails() {
        val contact = getSelectedItems().firstOrNull() ?: return
        activity.startContactDetailsIntentID(contact.rawId.toLong(), contact.source)
    }

    private fun viewNoteForContact() {
        val contact = getSelectedItems().firstOrNull() ?: return
        ContactNotesDialog(activity as SimpleActivity, contact.getNameToDisplay(), contact.photoUri, contact.rawId.toLong(), contact.source)
    }

    private fun viewContactRecentCalls() {
        val contact = getSelectedItems().firstOrNull() ?: return
        val mainActivity = activity as? MainActivity ?: return
        mainActivity.showContactCallHistory(contact.getNameToDisplay(), contact.photoUri,2)
        //finishActMode()
    }

    private fun askConfirmDelete() {
        val itemsCnt = selectedKeys.size
        val firstItem = getSelectedItems().firstOrNull() ?: return
        val baseString = resources.getString(R.string.deletion_confirmation)

        val question: CharSequence = if (itemsCnt == 1) {
            baseString.formatWithBold(firstItem.getNameToDisplay())
        } else {
            val items = resources.getQuantityString(R.plurals.delete_contacts, itemsCnt, itemsCnt)
            String.format(baseString, items)
        }

        ConfirmationDialog(activity, question) {
            activity.handlePermission(PERMISSION_WRITE_CONTACTS) {
                deleteContacts()
            }
        }
    }

    private fun deleteContacts() {
        if (selectedKeys.isEmpty()) return

        val progress = activity.findViewById<com.google.android.material.progressindicator.CircularProgressIndicator>(
            R.id.progress_indicator_main
        )

        activity.runOnUiThread {
            CacheContacts.bAnimateRunnig = true
            progress?.beVisible()
        }

        val contactsToRemove = getSelectedItems()
        val positions = getSelectedItemPositions()

        val idsToRemove = contactsToRemove
            .filter { it.source != MTS_PHONE }
            .mapNotNull { it.rawId }
            .toCollection(ArrayList())

        val photoUrisToRemove = contactsToRemove
            .filter { it.source == MTS_PHONE }
            .map { it.photoUri }
            .filter { it.isNotEmpty() }

        val idsToRemoveLocal = contactsToRemove
            .filter { it.source == MTS_PHONE }
            .mapNotNull { it.id }
            .toCollection(ArrayList())

        // FIX: AtomicInteger místo plain Int – přistupuje se z více vláken (background + callbacky)
        val pendingOps = AtomicInteger(0)

        fun onOperationFinished() {
            if (pendingOps.decrementAndGet() == 0) {
                activity.runOnUiThread {
                    contacts.removeAll(contactsToRemove.toSet())
                    removeSelectedItems(positions)
                    finishActMode()
                    CacheContacts.bAnimateRunnig = false
                    progress?.beGone()
                    CacheContacts.bInvalidateCache = true
                    RecentsQueryLimits.setRefreshState(true)
                    refreshItemsListener?.refreshItems() { refreshItemsListener?.refreshSearch() }
                }
            }
        }

        ensureBackgroundThread {
            if (idsToRemove.isNotEmpty()) {
                pendingOps.incrementAndGet()
                SimpleContactsHelper(activity).deleteContactRawIDs(idsToRemove) {
                    onOperationFinished()
                }
            }

            if (idsToRemoveLocal.isNotEmpty()) {
                pendingOps.incrementAndGet()
                idsToRemoveLocal.filter { it > 0 }.distinct()
                    .forEach { id -> activity.contactsDB.deleteContactId(id) }
                photoUrisToRemove.forEach { uri -> LocalContactPhotoStorage.delete(activity, uri) }
                onOperationFinished()
            }

            // obě prázdné → přímé ukončení bez čítače
            if (pendingOps.get() == 0) {
                activity.runOnUiThread {
                    CacheContacts.bAnimateRunnig = false
                    progress?.beGone()
                    contacts.removeAll(contactsToRemove.toSet())
                    removeSelectedItems(positions)
                    finishActMode()
                }
            }
        }
    }

    private fun getSelectedItems(): ArrayList<Contact> =
        contacts.filterTo(ArrayList()) { selectedKeys.contains(it.rawId) }

    private fun getSelectedPhoneNumber(): String? =
        getSelectedItems().firstOrNull()?.getPrimaryNumber()

    private fun getSelectedContact(): Contact? =
        getSelectedItems().firstOrNull()

    @SuppressLint("NewApi")
    private fun createShortcut() {
        val contact = contacts.firstOrNull { selectedKeys.contains(it.rawId) } ?: return
        val manager = activity.shortcutManager
        if (manager.isRequestPinShortcutSupported) {
            if (contact.phoneNumbers.size > 1) {
                SelectPhoneNumberDialog(activity, contact) { item ->
                    val selectedNumber = item.phone.value
                    proceedWithShortcutCreation(contact, selectedNumber)
                }
            } else {
                val number = contact.phoneNumbers.firstOrNull()?.value ?: return
                proceedWithShortcutCreation(contact, number)
            }
        }
    }

    private fun proceedWithShortcutCreation(contact: Contact, phoneNumber: String) {
        val manager = activity.shortcutManager
        SimpleContactsHelper(activity).getShortcutImage(contact.photoUri, contact.getNameToDisplay()) { image ->
            activity.runOnUiThread {
                activity.handlePermission(PERMISSION_CALL_PHONE) { hasPermission ->
                    val action = if (hasPermission) Intent.ACTION_CALL else Intent.ACTION_DIAL
                    val intent = Intent(action).apply {
                        data = Uri.fromParts("tel", phoneNumber, null)
                    }

                    val shortcut = ShortcutInfo.Builder(activity, contact.hashCode().toString())
                        .setShortLabel(contact.getNameToDisplay())
                        .setIcon(Icon.createWithBitmap(image))
                        .setIntent(intent)
                        .build()

                    manager.requestPinShortcut(shortcut, null)
                }
            }
        }
    }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        if (!activity.isDestroyed && !activity.isFinishing) {
            Binding.getByItemViewType(holder.itemViewType).bind(holder.itemView).apply {
                Glide.with(activity).clear(itemContactImage)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupView(binding: ItemViewBinding, contact: Contact, holder: ViewHolder) {
        binding.apply {
            root.setupViewBackground(activity)
            itemContactFrame.isSelected = selectedKeys.contains(contact.rawId)

            itemContactImage.apply {
                val iconSizePx = when (activity.config.fontSize) {
                    FONT_SIZE_SMALL ->
                        resources.getDimensionPixelSize(cz.mts.base.R.dimen.s_small_icon_size)
                    FONT_SIZE_MEDIUM ->
                        resources.getDimensionPixelSize(cz.mts.base.R.dimen.l_middle_icon_size)
                    FONT_SIZE_LARGE ->
                        resources.getDimensionPixelSize(cz.mts.base.R.dimen.xl_big_icon_size)
                    FONT_SIZE_EXTRA_LARGE ->
                        resources.getDimensionPixelSize(cz.mts.base.R.dimen.xxl_extrabig_icon_size)
                    else ->
                        resources.getDimensionPixelSize(cz.mts.base.R.dimen.xl_big_icon_size)
                }

                layoutParams = layoutParams.apply {
                    width = iconSizePx
                    height = iconSizePx
                }
                requestLayout()

                if (profileIconClick != null && viewType != VIEW_TYPE_GRID) {
                    setBackgroundResource(R.drawable.selector_clickable_circle)

                    setOnClickListener {
                        if (!actModeCallback.isSelectable) {
                            profileIconClick.invoke(contact)
                        } else {
                            holder.viewClicked(contact)
                        }
                    }
                    setOnLongClickListener {
                        holder.viewLongClicked()
                        true
                    }
                }
            }

            itemContactName.apply {
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize)

                val name = contact.getNameToDisplay()
                text = if (textToHighlight.isEmpty()) {
                    name
                } else if (t9Highlights != null) {
                    val match = t9Highlights?.get(contact.source to contact.rawId)
                    if (match == null || match.name != name) name else SpannableString(name).apply {
                        match.ranges.forEach { range ->
                            if (!range.isEmpty() && range.first >= 0 && range.last < name.length) {
                                setSpan(ForegroundColorSpan(properPrimaryColor), range.first,
                                    range.last + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            }
                        }
                    }
                } else {
                    val normalizedName = name.normalizeString()
                    val normalizedSearchText = textToHighlight.normalizeString()
                    if (normalizedName.contains(normalizedSearchText, true)) {
                        name.highlightTextPart(textToHighlight, properPrimaryColor)
                    } else {
                        name
                    }
                }
            }

            if (enableDrag && textToHighlight.isEmpty()) {
                dragHandleIcon.apply {
                    beVisibleIf(selectedKeys.isNotEmpty())
                    applyColorFilter(textColor)
                    setOnTouchListener { _, event ->
                        if (event.action == MotionEvent.ACTION_DOWN) {
                            startReorderDragListener?.requestDrag(holder)
                        }
                        false
                    }
                }
            } else {
                dragHandleIcon.apply {
                    beGone()
                    setOnTouchListener(null)
                }
            }

            if (!activity.isDestroyed) {
                SimpleContactsHelper(root.context).loadContactImage(
                    contact.photoUri,
                    itemContactImage,
                    contact.getNameToDisplay()
                )
            }
        }
    }

    override fun onRowMoved(fromPosition: Int, toPosition: Int) {
        activity.config.isCustomOrderSelected = true

        if (fromPosition < toPosition) {
            for (i in fromPosition until toPosition) {
                Collections.swap(contacts, i, i + 1)
            }
        } else {
            for (i in fromPosition downTo toPosition + 1) {
                Collections.swap(contacts, i, i - 1)
            }
        }

        notifyItemMoved(fromPosition, toPosition)
    }

    override fun onRowSelected(myViewHolder: ViewHolder?) {}

    override fun onRowClear(myViewHolder: ViewHolder?) {
        onDragEndListener?.invoke()
    }

    override fun zoomIn() {
        val layoutManager = recyclerView.layoutManager
        if (layoutManager is GridLayoutManager) {
            val currentSpanCount = layoutManager.spanCount
            val newSpanCount = (currentSpanCount - 1).coerceIn(1, CONTACTS_GRID_MAX_COLUMNS_COUNT)
            layoutManager.spanCount = newSpanCount
            recyclerView.requestLayout()
            onSpanCountListener(newSpanCount)
        }
    }

    override fun zoomOut() {
        val layoutManager = recyclerView.layoutManager
        if (layoutManager is GridLayoutManager) {
            val currentSpanCount = layoutManager.spanCount
            val newSpanCount = (currentSpanCount + 1).coerceIn(1, CONTACTS_GRID_MAX_COLUMNS_COUNT)
            layoutManager.spanCount = newSpanCount
            recyclerView.requestLayout()
            onSpanCountListener(newSpanCount)
        }
    }

    private sealed interface Binding {
        companion object {
            fun getByItemViewType(viewType: Int): Binding {
                return when (viewType) {
                    VIEW_TYPE_GRID -> ItemContactGrid
                    else -> ItemContact
                }
            }
        }

        fun inflate(layoutInflater: LayoutInflater, viewGroup: ViewGroup, attachToRoot: Boolean): ItemViewBinding
        fun bind(view: View): ItemViewBinding

        data object ItemContactGrid : Binding {
            override fun inflate(layoutInflater: LayoutInflater, viewGroup: ViewGroup, attachToRoot: Boolean): ItemViewBinding {
                return ItemContactGridBindingAdapter(ItemContactWithoutNumberGridBinding.inflate(layoutInflater, viewGroup, attachToRoot))
            }

            override fun bind(view: View): ItemViewBinding {
                return ItemContactGridBindingAdapter(ItemContactWithoutNumberGridBinding.bind(view))
            }
        }

        data object ItemContact : Binding {
            override fun inflate(layoutInflater: LayoutInflater, viewGroup: ViewGroup, attachToRoot: Boolean): ItemViewBinding {
                return ItemContactBindingAdapter(ItemContactWithoutNumberBinding.inflate(layoutInflater, viewGroup, attachToRoot))
            }

            override fun bind(view: View): ItemViewBinding {
                return ItemContactBindingAdapter(ItemContactWithoutNumberBinding.bind(view))
            }
        }
    }

    private interface ItemViewBinding : ViewBinding {
        val itemContactName: TextView
        val itemContactImage: ImageView
        val itemContactFrame: ConstraintLayout
        val dragHandleIcon: ImageView
    }

    private class ItemContactGridBindingAdapter(val binding: ItemContactWithoutNumberGridBinding) : ItemViewBinding {
        override val itemContactName = binding.itemContactName
        override val itemContactImage = binding.itemContactImage
        override val itemContactFrame = binding.itemContactFrame
        override val dragHandleIcon = binding.dragHandleIcon
        override fun getRoot(): View = binding.root
    }

    private class ItemContactBindingAdapter(val binding: ItemContactWithoutNumberBinding) : ItemViewBinding {
        override val itemContactName = binding.itemContactName
        override val itemContactImage = binding.itemContactImage
        override val itemContactFrame = binding.itemContactFrame
        override val dragHandleIcon = binding.dragHandleIcon
        override fun getRoot(): View = binding.root
    }
}
