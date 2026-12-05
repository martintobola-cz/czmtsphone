package cz.mts.phone.activities

import android.os.Bundle
import android.provider.Telephony
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cz.mts.phone.helpers.CacheContacts
import cz.mts.base.extensions.beGone
import cz.mts.base.extensions.getProperBackgroundColor
import cz.mts.base.extensions.getProperPrimaryColor
import cz.mts.base.extensions.toast
import cz.mts.base.extensions.updateTextColors
import cz.mts.base.extensions.viewBinding
import cz.mts.base.helpers.NavigationIcon
import cz.mts.base.helpers.PERMISSION_READ_PHONE_STATE
import cz.mts.base.helpers.ensureBackgroundThread
import cz.mts.phone.adapters.ThreadAdapter
import cz.mts.phone.databinding.ActivityThreadBinding
import cz.mts.phone.extensions.getMessages
import cz.mts.phone.extensions.getThreadParticipants
import cz.mts.base.helpers.THREAD_ID
import cz.mts.base.helpers.THREAD_TITLE
import cz.mts.phone.models.Message
import cz.mts.phone.models.ThreadItem
import cz.mts.phone.models.ThreadItem.ThreadDateTime
import cz.mts.phone.models.ThreadItem.ThreadError
import cz.mts.phone.models.ThreadItem.ThreadSending
import cz.mts.phone.models.ThreadItem.ThreadSent
import android.graphics.drawable.InsetDrawable
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.lifecycleScope
import cz.mts.base.extensions.density
import cz.mts.phone.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Zredukovaná verze: jen zobrazení konverzace čtené ze systému.
 * Bez odesílání, příloh, plánovaných zpráv, koše, menu a Room databáze.
 */
class ThreadActivity : SimpleActivity() {
    private var threadId = 0L
    private var messages: List<Message> = emptyList()
    private var threadItems: List<ThreadItem> = emptyList()
    private var scrollHideJob: Job? = null
    private var canLoad = false

    @Volatile
    private var isLoading = false
    private var loadingOlderMessages = false
    private var allMessagesFetched = false

    private val binding by viewBinding(ActivityThreadBinding::inflate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupEdgeToEdge(padBottomImeAndSystem = listOf(binding.threadMessagesList))
        setupMaterialScrollListener(null, binding.threadAppbar)

        threadId = intent.getLongExtra(THREAD_ID, 0L)
        if (threadId == 0L) {
            toast(cz.mts.base.R.string.unknown_error_occurred)
            finish()
            return
        }

        intent.getStringExtra(THREAD_TITLE)?.let { binding.threadToolbar.title = it }

        // zatím jen čtení - schovat všechno kolem psaní zpráv
        binding.messageHolder.root.beGone()
        binding.shortCodeHolder.root.beGone()
        binding.threadAddContacts.beGone()

        setupScrollListener()
        setupScrollIndicator()
        binding.scrollToBottomFab.setOnClickListener { scrollToBottom() }

        // READ_PHONE_STATE je potřeba kvůli číslům SIM u oddělovačů data
        handlePermission(PERMISSION_READ_PHONE_STATE) { granted ->
            if (granted) {
                canLoad = true
                loadMessages()
            } else {
                finish()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(
            topAppBar = binding.threadAppbar,
            navigationIcon = NavigationIcon.Arrow,
            topBarColor = getProperBackgroundColor()
        )
        updateTextColors(binding.threadHolder)
        binding.threadHolder.setBackgroundColor(getProperBackgroundColor())
        tintScrollIndicator()
        getOrCreateThreadAdapter().updateSims()

        if (canLoad) {
            loadMessages()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Data
    // ---------------------------------------------------------------------------------------

    private fun loadMessages() {
        if (isLoading) return
        isLoading = true

        // getMessages() bere jména a fotky z CacheContacts, takže musí být načtená
        CacheContacts.getCachedContacts(this) {
            ensureBackgroundThread {
                try {
                    allMessagesFetched = false
                    messages = getMessages(threadId)
                    val items = getThreadItems()

                    val needsTitle = binding.threadToolbar.title.isNullOrEmpty()
                    val fallbackTitle = if (needsTitle) {
                        getThreadParticipants(threadId).joinToString(", ") { it.name }
                    } else {
                        ""
                    }

                    runOnUiThread {
                        threadItems = items
                        if (needsTitle) binding.threadToolbar.title = fallbackTitle
                        getOrCreateThreadAdapter().updateMessages(items)
                    }
                } finally {
                    isLoading = false
                }
            }
        }
    }

    private fun tryLoadMoreMessages() {
        val layoutManager = binding.threadMessagesList.layoutManager as LinearLayoutManager
        if (layoutManager.findFirstVisibleItemPosition() <= PREFETCH_THRESHOLD) {
            loadMoreMessages()
        }
    }

    private fun loadMoreMessages() {
        val snapshot = messages
        if (snapshot.isEmpty() || allMessagesFetched || loadingOlderMessages) return

        loadingOlderMessages = true
        val cutoff = snapshot.first().date
        ensureBackgroundThread {
            try {
                val known = snapshot.map { it.getStableId() }.toHashSet()
                val older = getMessages(threadId, cutoff).filter { it.getStableId() !in known }
                if (older.isEmpty()) {
                    allMessagesFetched = true
                } else {
                    messages = (older + snapshot).sortedWith(
                        compareBy<Message> { it.date }.thenBy { it.id }
                    )
                }

                val items = getThreadItems()
                runOnUiThread {
                    threadItems = items
                    getOrCreateThreadAdapter().updateMessages(items)
                }
            } finally {
                loadingOlderMessages = false
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Seznam
    // ---------------------------------------------------------------------------------------

    private fun getOrCreateThreadAdapter(): ThreadAdapter {
        var currAdapter = binding.threadMessagesList.adapter
        if (currAdapter == null) {
            currAdapter = ThreadAdapter(
                activity = this,
                recyclerView = binding.threadMessagesList,
                itemClick = { /* zatím nic */ }
            )
            binding.threadMessagesList.adapter = currAdapter
        }
        return currAdapter as ThreadAdapter
    }

    private fun setupScrollListener() {
        binding.threadMessagesList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                tryLoadMoreMessages()
                val layoutManager = recyclerView.layoutManager as LinearLayoutManager
                val lastVisible = layoutManager.findLastCompletelyVisibleItemPosition()
                val itemCount = recyclerView.adapter?.itemCount ?: 0
                val isCloseToBottom = lastVisible >= itemCount - SCROLL_TO_BOTTOM_FAB_LIMIT
                if (isCloseToBottom) binding.scrollToBottomFab.hide() else binding.scrollToBottomFab.show()
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) tryLoadMoreMessages()
            }
        })
    }

    private fun scrollToBottom() {
        val position = getOrCreateThreadAdapter().currentList.lastIndex
        if (position >= 0) {
            binding.threadMessagesList.smoothScrollToPosition(position)
        }
    }


    private fun tintScrollIndicator() {
        val baseDrawable = ContextCompat.getDrawable(this, R.drawable.scroll_indicator_bg)
            ?.mutate() ?: return
        DrawableCompat.setTint(baseDrawable, getProperPrimaryColor())
        val density = density()
        binding.scrollIndicator.background = InsetDrawable(
            baseDrawable,
            (24 * density).toInt(),
            0,
            (4 * density).toInt(),
            0
        )
    }

    private fun scheduleHideScrollIndicator() {
        val indicator = binding.scrollIndicator
        scrollHideJob?.cancel()
        scrollHideJob = lifecycleScope.launch {
            delay(1300)
            indicator.animate().alpha(0f).withEndAction {
                indicator.visibility = View.INVISIBLE
                indicator.alpha = 1f
            }
        }
    }

    private fun setupScrollIndicator() {
        val indicator = binding.scrollIndicator
        val recycler = binding.threadMessagesList

        tintScrollIndicator()

        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val offset = rv.computeVerticalScrollOffset().toFloat()
                val extent = rv.computeVerticalScrollExtent().toFloat()
                val range = rv.computeVerticalScrollRange().toFloat()

                if (range <= extent) {
                    indicator.visibility = View.INVISIBLE
                    return
                }

                val fraction = offset / (range - extent)
                if (indicator.height > 0) {
                    val maxY = rv.height - rv.paddingBottom - indicator.height.toFloat()
                    indicator.translationY = fraction * maxY
                }
                indicator.visibility = View.VISIBLE
                scheduleHideScrollIndicator()
            }
        })

        indicator.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    scrollHideJob?.cancel()
                    indicator.animate().cancel()
                    indicator.alpha = 1f
                    indicator.visibility = View.VISIBLE
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val location = IntArray(2)
                    recycler.getLocationOnScreen(location)
                    val recyclerTopOnScreen = location[1].toFloat()

                    val rawY = event.rawY - recyclerTopOnScreen - (indicator.height / 2f)
                    val fraction = (rawY / (recycler.height - recycler.paddingBottom - indicator.height))
                        .coerceIn(0f, 1f)

                    val range = recycler.computeVerticalScrollRange().toFloat()
                    val extent = recycler.computeVerticalScrollExtent().toFloat()
                    val targetOffset = (fraction * (range - extent)).toInt()

                    recycler.scrollBy(0, targetOffset - recycler.computeVerticalScrollOffset())
                    scrollHideJob?.cancel()
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    if (event.action == MotionEvent.ACTION_UP) v.performClick()
                    scheduleHideScrollIndicator()
                    true
                }

                else -> false
            }
        }
    }

    private fun shouldShowThreadDateTime(
        message: Message,
        prevDateTime: Int,
        prevSIMId: Int,
    ): Boolean {
        val isSentFromDifferentKnownSIM =
            prevSIMId != -1 && message.subscriptionId != -1 && prevSIMId != message.subscriptionId
        return message.date - prevDateTime > MIN_DATE_TIME_DIFF_SECS || isSentFromDifferentKnownSIM
    }

    private fun getThreadItems(): List<ThreadItem> {
        if (isFinishing) {
            return emptyList()
        }

        val snapshot = messages
        val items = ArrayList<ThreadItem>()

        var prevDateTime = 0
        var prevSIMId = -2
        val cnt = snapshot.size
        for (i in 0 until cnt) {
            val message = snapshot.getOrNull(i) ?: continue
            if (shouldShowThreadDateTime(message, prevDateTime, prevSIMId)) {
                items.add(ThreadDateTime(message.date, message.subscriptionId))
                prevDateTime = message.date
            }
            items.add(message)
            // ... zbytek (ThreadError, ThreadSending, ThreadSent) beze změny
            if (message.type == Telephony.Sms.MESSAGE_TYPE_FAILED) {
                items.add(ThreadError(message.id, message.body))
            }

            if (message.type == Telephony.Sms.MESSAGE_TYPE_OUTBOX) {
                items.add(ThreadSending(message.id))
            }

            if (i == cnt - 1 && message.type == Telephony.Sms.MESSAGE_TYPE_SENT) {
                items.add(
                    ThreadSent(
                        messageId = message.id,
                        delivered = message.status == Telephony.Sms.STATUS_COMPLETE
                    )
                )
            }
            prevSIMId = message.subscriptionId
        }

        return items
    }



    companion object {
        private const val MIN_DATE_TIME_DIFF_SECS = 300
        private const val SCROLL_TO_BOTTOM_FAB_LIMIT = 20
        private const val PREFETCH_THRESHOLD = 45
    }
}
