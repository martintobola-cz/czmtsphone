package cz.mts.phone.adapters

import android.annotation.SuppressLint
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Parcelable
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.qtalk.recyclerviewfastscroller.RecyclerViewFastScroller
import cz.mts.base.adapters.MyRecyclerViewListAdapterSms
import cz.mts.base.extensions.adjustAlpha
import cz.mts.base.extensions.applyColorFilter
import cz.mts.base.extensions.beGone
import cz.mts.base.extensions.beVisible
import cz.mts.base.extensions.beVisibleIf
import cz.mts.base.extensions.formatDateOrTime
import cz.mts.base.extensions.formatTime
import cz.mts.base.extensions.getContrastColor
import cz.mts.base.extensions.getTextSize
import cz.mts.base.extensions.setupViewBackground
import cz.mts.base.extensions.toDayCode
import cz.mts.base.helpers.*
import cz.mts.base.helpers.SimpleContactsHelper
import cz.mts.base.helpers.ensureBackgroundThread
import cz.mts.base.views.MyRecyclerView
import cz.mts.phone.R
import cz.mts.phone.activities.SimpleActivity
import cz.mts.phone.databinding.ItemConversationBinding
import cz.mts.phone.databinding.ItemRecentsDateBinding
import cz.mts.phone.helpers.SimCache
import cz.mts.phone.extensions.getAllDrafts
import cz.mts.phone.models.Conversation
import cz.mts.phone.models.ConversationListItem
import cz.mts.phone.models.SIMAccount
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Suppress("LeakingThis")
abstract class BaseConversationsAdapter(
    activity: SimpleActivity,
    recyclerView: MyRecyclerView,
    onRefresh: () -> Unit,
    itemClick: (Conversation) -> Unit,
) : MyRecyclerViewListAdapterSms<ConversationListItem>(
    activity = activity,
    recyclerView = recyclerView,
    diffUtil = ConversationDiffCallback(),
    // klik na hlavičku se ignoruje, ven jde jen Conversation
    itemClick = { item -> if (item is ConversationListItem.Entry) itemClick(item.conversation) },
    onRefresh = onRefresh
),
    RecyclerViewFastScroller.OnPopupTextUpdate {

    private var fontSize = activity.getTextSize()
    private var drafts = HashMap<Long, String>()

    // SIM karty podle subscriptionId (pro ikonu SIM na druhém řádku)
    private var simAccounts: Map<Int, SIMAccount> = emptyMap()
    private var areMultipleSIMsAvailable = false

    private var recyclerViewState: Parcelable? = null

    private var todayCode: String = LocalDate.now().toDayCode()
    private var yesterdayCode: String = LocalDate.now().minusDays(1).toDayCode()

    init {
        setupDragListener(true)
        setHasStableIds(true)
        updateDrafts()

        registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() = restoreRecyclerViewState()
            override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) =
                restoreRecyclerViewState()

            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) =
                restoreRecyclerViewState()
        })
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateFontSize() {
        fontSize = activity.getTextSize()
        notifyDataSetChanged()
    }

    /** Volat v onResume – po půlnoci se přepíše Dnes/Včera v hlavičkách. */
    fun updateTodayCode(now: LocalDate = LocalDate.now()) {
        val newToday = now.toDayCode()
        val newYesterday = now.minusDays(1).toDayCode()
        if (todayCode != newToday || yesterdayCode != newYesterday) {
            todayCode = newToday
            yesterdayCode = newYesterday
            notifyItemRangeChanged(0, itemCount, PAYLOAD_DAY_CHANGE)
        }
    }

    /** Vstup musí být seřazený od nejnovější; hlavičky se vkládají při změně dne. */
    fun updateConversations(
        newConversations: ArrayList<Conversation>,
        commitCallback: (() -> Unit)? = null,
    ) {
        saveRecyclerViewState()
        submitConversations(newConversations, commitCallback)
    }

    protected fun submitConversations(
        conversations: List<Conversation>,
        commitCallback: (() -> Unit)? = null,
    ) {
        submitList(buildItems(conversations), commitCallback)
    }

    protected fun currentConversations(): List<Conversation> =
        currentList.filterIsInstance<ConversationListItem.Entry>().map { it.conversation }

    private fun buildItems(conversations: List<Conversation>): List<ConversationListItem> {
        val result = ArrayList<ConversationListItem>(conversations.size + 16)
        var lastDay = ""
        for (conversation in conversations) {
            val ts = conversation.date * 1000L
            val dayCode = ts.toDayCode("yyyy-MM-dd")
            if (dayCode != lastDay) {
                result += ConversationListItem.Header(ts, dayCode)
                lastDay = dayCode
            }
            result += ConversationListItem.Entry(conversation)
        }
        return result
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateDrafts() {
        ensureBackgroundThread {
            val newDrafts = HashMap<Long, String>()
            fetchDrafts(newDrafts)

            val newMultiSim = SimCache.areMultipleSIMsAvailable(activity)
            val newSims: Map<Int, SIMAccount> = SimCache.getSimsBySubscriptionId(activity)

            activity.runOnUiThread {
                val draftsChanged = drafts.hashCode() != newDrafts.hashCode()
                val simsChanged = newMultiSim != areMultipleSIMsAvailable ||
                    simSignature(newSims) != simSignature(simAccounts)
                if (draftsChanged || simsChanged) {
                    drafts = newDrafts
                    areMultipleSIMsAvailable = newMultiSim
                    simAccounts = newSims
                    notifyDataSetChanged()
                }
            }
        }
    }

    private fun simSignature(sims: Map<Int, SIMAccount>) =
        sims.values.map { Triple(it.subscriptionId, it.indexid, it.color) }.sortedBy { it.first }

    // ---------------------------------------------------------------------------------------
    // Výběr – klíč je threadId (hashCode celé Conversation se mění s každou změnou snippetu)
    // ---------------------------------------------------------------------------------------

    protected fun selectionKeyOf(conversation: Conversation): Int = conversation.threadId.hashCode()

    override fun getSelectableItemCount() =
        currentList.count { it is ConversationListItem.Entry }

    protected fun getSelectedItems(): ArrayList<Conversation> = ArrayList(
        currentConversations().filter { selectedKeys.contains(selectionKeyOf(it)) }
    )

    override fun getIsItemSelectable(position: Int) =
        currentList.getOrNull(position) is ConversationListItem.Entry

    override fun getItemSelectionKey(position: Int): Int? =
        (currentList.getOrNull(position) as? ConversationListItem.Entry)
            ?.let { selectionKeyOf(it.conversation) }

    override fun getItemKeyPosition(key: Int) = currentList.indexOfFirst {
        it is ConversationListItem.Entry && selectionKeyOf(it.conversation) == key
    }

    override fun onActionModeCreated() {}

    override fun onActionModeDestroyed() {}

    // ---------------------------------------------------------------------------------------
    // Holdery
    // ---------------------------------------------------------------------------------------

    override fun getItemId(position: Int) = getItem(position).stableId()

    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is ConversationListItem.Header -> VIEW_TYPE_DATE
        is ConversationListItem.Entry -> VIEW_TYPE_CONVERSATION
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        return when (viewType) {
            VIEW_TYPE_DATE -> DateViewHolder(
                ItemRecentsDateBinding.inflate(layoutInflater, parent, false)
            )

            else -> ConversationViewHolder(
                ItemConversationBinding.inflate(layoutInflater, parent, false)
            )
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is ConversationListItem.Header -> (holder as DateViewHolder).bind(item)
            is ConversationListItem.Entry -> (holder as ConversationViewHolder).bind(item)
        }
        bindViewHolder(holder)
    }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        if (!activity.isDestroyed && !activity.isFinishing && holder is ConversationViewHolder) {
            Glide.with(activity).clear(holder.binding.conversationImage)
        }
    }

    private fun fetchDrafts(drafts: HashMap<Long, String>) {
        drafts.clear()
        for ((threadId, draft) in activity.getAllDrafts()) {
            drafts[threadId] = draft
        }
    }

    // Stejná logika jako u RecentCallDateViewHolder
    private fun headerText(timestamp: Long): String {
        val itemDay = Instant.ofEpochMilli(timestamp)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .toDayCode()

        return when (itemDay) {
            todayCode -> activity.getString(R.string.today)
            yesterdayCode -> activity.getString(R.string.yesterday)
            else -> timestamp.formatDateOrTime(
                context = activity,
                hideTimeOnOtherDays = true,
                showCurrentYear = false,
                hideTodaysDate = true,
                showDayIfUserWant = true
            )
        }
    }

    private inner class DateViewHolder(
        val binding: ItemRecentsDateBinding
    ) : ViewHolder(binding.root) {

        fun bind(header: ConversationListItem.Header) {
            binding.dateTextView.apply {
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize * 0.76f)
                text = headerText(header.timestamp)
            }
        }
    }

    private inner class ConversationViewHolder(
        val binding: ItemConversationBinding
    ) : ViewHolder(binding.root) {

        // typeface z XML, aby se při recyklaci nehromadil bold
        private val bodyTypeface: Typeface? = binding.conversationBodyShort.typeface
        private val addressTypeface: Typeface? = binding.conversationAddress.typeface
        private val timeTypeface: Typeface? = binding.conversationDate.typeface

        val simDrawable1 =
            AppCompatResources.getDrawable(activity, R.drawable.ic_sim1)?.mutate()
        val simDrawable2 =
            AppCompatResources.getDrawable(activity, R.drawable.ic_sim2)?.mutate()

        fun bind(entry: ConversationListItem.Entry) {
            bindView(
                item = entry,
                allowSingleClick = true,
                allowLongClick = true
            ) { _, _ ->
                setup(entry.conversation)
            }
        }

        private fun setup(conversation: Conversation) {
            val res = binding.root.context.resources
            val smallTextSize = fontSize * 0.8f
            val isUnread = !conversation.read
            val secondaryColor = textColor.adjustAlpha(0.6f)
            // přečtené = sekundární barva jako v recent, nepřečtené = plná
            val secondLineColor = if (isUnread) textColor else secondaryColor

            val iconSizePx: Int = when (baseConfig.fontSize) {
                FONT_SIZE_SMALL ->
                    res.getDimensionPixelSize(cz.mts.base.R.dimen.s_small_icon_size)
                FONT_SIZE_MEDIUM ->
                    res.getDimensionPixelSize(cz.mts.base.R.dimen.l_middle_icon_size)
                FONT_SIZE_LARGE ->
                    res.getDimensionPixelSize(cz.mts.base.R.dimen.xl_big_icon_size)
                FONT_SIZE_EXTRA_LARGE ->
                    res.getDimensionPixelSize(cz.mts.base.R.dimen.xxl_extrabig_icon_size)
                else ->
                    res.getDimensionPixelSize(cz.mts.base.R.dimen.xl_big_icon_size)
            }

            binding.apply {
                root.setupViewBackground(activity)
                root.isSelected = selectedKeys.contains(selectionKeyOf(conversation))

                val smsDraft = drafts[conversation.threadId]

                conversationAddress.apply {
                    text = conversation.title
                    setTextColor(textColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize)
                    setTypeface(addressTypeface, if (isUnread) Typeface.BOLD else Typeface.NORMAL)
                }

                conversationDate.apply {
                    text = (conversation.date * 1000L).formatTime(activity)
                    setTextColor(secondLineColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, smallTextSize)
                    setTypeface(timeTypeface, if (isUnread) Typeface.BOLD else Typeface.NORMAL)
                }

                val sim = if (areMultipleSIMsAvailable && conversation.subscriptionId != -1) {
                    simAccounts[conversation.subscriptionId]
                } else {
                    null
                }
                conversationSimImage.beVisibleIf(sim != null)
                conversationSimId.beGone()   // číslo je ve vektoru; updateSimUI ho zapne jen ve fallbacku
                if (sim != null) updateSimUI(sim)

                conversationDateSeparator.apply {
                    setTextColor(secondLineColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, smallTextSize)
                }

                draftIndicator.apply {
                    beVisibleIf(!smsDraft.isNullOrEmpty())
                    setTextColor(properPrimaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, smallTextSize)
                }

                val style = if (isUnread) {
                    if (conversation.isScheduled) Typeface.BOLD_ITALIC else Typeface.BOLD
                } else {
                    if (conversation.isScheduled) Typeface.ITALIC else Typeface.NORMAL
                }
                conversationBodyShort.apply {
                    text = smsDraft ?: conversation.snippet
                    setTextColor(secondLineColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, smallTextSize)
                    setTypeface(bodyTypeface, style)
                }

                setupBadgeCount(unreadCountBadge, isUnread, conversation.unreadCount)

                // velikost avataru podle fontSize, stejně jako v recent
                conversationImage.layoutParams?.let { lp ->
                    if (lp.width != iconSizePx || lp.height != iconSizePx) {
                        lp.width = iconSizePx
                        lp.height = iconSizePx
                        conversationImage.layoutParams = lp
                    }
                }

                // u skupinových konverzací je místo písmene ikona
                val placeholder = if (conversation.isGroupConversation) {
                    SimpleContactsHelper(activity).getColoredGroupIcon(conversation.title)
                } else {
                    null
                }

                SimpleContactsHelper(activity).loadContactImage(
                    path = conversation.photoUri,
                    imageView = conversationImage,
                    placeholderName = conversation.title,
                    placeholderImage = placeholder
                )
            }
        }
    }

    private fun ConversationViewHolder.updateSimUI(sim: SIMAccount) {
        val usableDrawable = when (sim.indexid) {
            1 -> simDrawable1
            2 -> simDrawable2
            else -> null
        }

        binding.conversationSimImage.alpha = 1f
        if (usableDrawable != null) {
            usableDrawable.mutate().setTintMode(PorterDuff.Mode.SRC_IN)
            usableDrawable.setTint(sim.color or 0xFF000000.toInt())
            binding.conversationSimImage.setImageDrawable(usableDrawable)
            binding.conversationSimId.beGone()
        } else {
            // obecná ikona bez čísla, číslo se doplní ručně
            binding.conversationSimImage.applyColorFilter(sim.color)
            binding.conversationSimId.apply {
                beVisible()
                setTextColor(sim.color.getContrastColor())
                text = sim.indexid.toString()
            }
        }
    }

    private fun setupBadgeCount(view: TextView, isUnread: Boolean, count: Int) {
        view.apply {
            beVisibleIf(isUnread)
            if (isUnread) {
                text = when {
                    count > MAX_UNREAD_BADGE_COUNT -> "$MAX_UNREAD_BADGE_COUNT+"
                    count == 0 -> ""
                    else -> count.toString()
                }
                setTextColor(properPrimaryColor.getContrastColor())
                // bublina kreslená v kódu (nezávisí na drawable/circle_background ani na tintu)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(properPrimaryColor)
                }
            }
        }
    }

    // text bubliny fast scrolleru: u hlavičky datum, u konverzace jméno
    override fun onChange(position: Int): String =
        when (val item = currentList.getOrNull(position)) {
            is ConversationListItem.Header -> headerText(item.timestamp)
            is ConversationListItem.Entry -> item.conversation.title
            null -> ""
        }

    private fun saveRecyclerViewState() {
        recyclerViewState = recyclerView.layoutManager?.onSaveInstanceState()
    }

    private fun restoreRecyclerViewState() {
        recyclerView.layoutManager?.onRestoreInstanceState(recyclerViewState)
    }

    private class ConversationDiffCallback : DiffUtil.ItemCallback<ConversationListItem>() {
        override fun areItemsTheSame(
            oldItem: ConversationListItem,
            newItem: ConversationListItem
        ) = oldItem.stableId() == newItem.stableId()

        override fun areContentsTheSame(
            oldItem: ConversationListItem,
            newItem: ConversationListItem
        ): Boolean = when {
            oldItem is ConversationListItem.Header && newItem is ConversationListItem.Header ->
                oldItem.timestamp == newItem.timestamp && oldItem.dayCode == newItem.dayCode

            oldItem is ConversationListItem.Entry && newItem is ConversationListItem.Entry ->
                Conversation.areContentsTheSame(oldItem.conversation, newItem.conversation)

            else -> false
        }
    }

    companion object {
        private const val MAX_UNREAD_BADGE_COUNT = 99
        private const val VIEW_TYPE_DATE = 0
        private const val VIEW_TYPE_CONVERSATION = 1
        private const val PAYLOAD_DAY_CHANGE = "PAYLOAD_DAY_CHANGE"
    }
}
