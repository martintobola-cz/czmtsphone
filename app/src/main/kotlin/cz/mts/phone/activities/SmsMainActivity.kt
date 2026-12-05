package cz.mts.phone.activities

import android.content.Intent
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import cz.mts.base.extensions.adjustAlpha
import cz.mts.base.extensions.areSystemAnimationsEnabled
import cz.mts.base.extensions.beGone
import cz.mts.base.extensions.beVisible
import cz.mts.base.extensions.beVisibleIf
import cz.mts.base.extensions.density
import cz.mts.base.extensions.getProperBackgroundColor
import cz.mts.base.extensions.getProperPrimaryColor
import cz.mts.base.extensions.getProperTextColor
import cz.mts.base.extensions.hasPermission
import cz.mts.base.extensions.hideKeyboard
import cz.mts.base.extensions.underlineText
import cz.mts.base.extensions.updateTextColors
import cz.mts.base.extensions.viewBinding
import cz.mts.base.helpers.LOWER_ALPHA
import cz.mts.base.helpers.PERMISSION_READ_CONTACTS
import cz.mts.base.helpers.PERMISSION_READ_SMS
import cz.mts.base.helpers.THREAD_ID
import cz.mts.base.helpers.THREAD_TITLE
import cz.mts.base.helpers.ensureBackgroundThread
import cz.mts.phone.R
import cz.mts.phone.adapters.ConversationsAdapter
import cz.mts.phone.databinding.ActivitySmsMainBinding
import cz.mts.phone.extensions.getConversations
import cz.mts.phone.helpers.CacheContacts
import cz.mts.base.extensions.baseConfig as config
import cz.mts.phone.models.Conversation

/**
 * Zredukovaná verze: jen seznam konverzací čtený přímo ze systémového SMS providera
 * (bez menu, action menu, vyhledávání, Room databáze, role výchozí SMS aplikace a EventBusu).
 */
class SmsMainActivity : SimpleActivity() {
    override var isSearchBarEnabled = true

    private var storedTextColor = 0
    private var storedFontSize = 0
    private var canLoad = false
    private var scrollHideJob: Job? = null

    // guard proti souběžnému načítání; požadavek za běhu se zapamatuje a provede se po dokončení
    @Volatile
    private var isLoading = false
    @Volatile
    private var reloadRequested = false
    private var wasPaused = false

    private val binding by viewBinding(ActivitySmsMainBinding::inflate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupOptionsMenu()
        setupEdgeToEdge(
            padBottomImeAndSystem = listOf(binding.conversationsList),
            moveBottomSystem = listOf(binding.conversationsFab)
        )
        initMessenger()
        setupScrollIndicator()
        askPermissions()
    }

    override fun onResume() {
        super.onResume()
        binding.mainMenu.updateColors()

        getOrCreateConversationsAdapter().apply {
            if (storedTextColor != getProperTextColor()) {
                updateTextColor(getProperTextColor())
            }

            if (storedFontSize != config.fontSize) {
                updateFontSize()
            }

            updateDrafts()
            updateTodayCode()
        }

        updateTextColors(binding.mainCoordinator)
        binding.searchHolder.setBackgroundColor(getProperBackgroundColor())

        val properPrimaryColor = getProperPrimaryColor()
        binding.noConversationsPlaceholder2.setTextColor(properPrimaryColor)
        binding.noConversationsPlaceholder2.underlineText()
        tintScrollIndicator()
        binding.conversationsProgressBar.setIndicatorColor(properPrimaryColor)
        binding.conversationsProgressBar.trackColor = properPrimaryColor.adjustAlpha(LOWER_ALPHA)

        // návrat z pauzy (např. z vlákna) = data se mohla změnit, takže se případný běžící
        // load po dokončení zopakuje; při startu (onCreate -> onResume) se nic nezdvojuje
        val returning = wasPaused
        wasPaused = false
        if (canLoad) {
            loadConversations(reloadIfBusy = returning)
        }
    }

    override fun onPause() {
        super.onPause()
        wasPaused = true
        storeStateVariables()
    }

    override fun onBackPressedCompat(): Boolean {
        return if (binding.mainMenu.isSearchOpen) {
            binding.mainMenu.closeSearch()
            true
        } else {
            false
        }
    }

    private fun setupOptionsMenu() {
        // menu je zatím prázdné - nic se nenafukuje a neposlouchají se kliknutí
        //XXXABCbinding.mainMenu.toggleHideOnScroll(true)
        binding.mainMenu.setupMenu()
    }

    private fun initMessenger() {
        storeStateVariables()

        binding.noConversationsPlaceholder2.setOnClickListener { launchNewConversation() }
        binding.conversationsFab.setOnClickListener { launchNewConversation() }
    }

    private fun storeStateVariables() {
        storedTextColor = getProperTextColor()
        storedFontSize = config.fontSize
    }

    // ---------------------------------------------------------------------------------------
    // Data
    // ---------------------------------------------------------------------------------------

    // READ_SMS je nutné, READ_CONTACTS je volitelné (bez něj se nezobrazí jména kontaktů)
    private fun askPermissions() {
        handlePermission(PERMISSION_READ_SMS) { smsGranted ->
            if (smsGranted) {
                handlePermission(PERMISSION_READ_CONTACTS) {
                    canLoad = true
                    loadConversations()
                }
            } else {
                showOrHideProgress(false)
                showOrHidePlaceholder(true)
            }
        }
    }

    private fun loadConversations(reloadIfBusy: Boolean = false) {

        if (!hasPermission(PERMISSION_READ_SMS)) {
            showOrHideProgress(false)
            showOrHidePlaceholder(true)
            return
        }
        if (isLoading) {
            if (reloadIfBusy) reloadRequested = true
            return
        }
        isLoading = true

        if (getOrCreateConversationsAdapter().itemCount == 0) {
            showOrHideProgress(true)
        }

        // nejdřív načíst/ověřit cache kontaktů, pak teprve číst konverzace
        CacheContacts.getCachedContacts(this) {
            ensureBackgroundThread {
                try {
                    val conversations = ArrayList(getConversations().filter { !it.isArchived })
                    runOnUiThread { setupConversations(conversations) }
                } catch (e: SecurityException) {
                    // oprávnění chybí v manifestu nebo bylo odebráno
                    runOnUiThread {
                        showOrHideProgress(false)
                        showOrHidePlaceholder(true)
                    }
                } finally {
                    isLoading = false
                    if (reloadRequested) {
                        reloadRequested = false
                        runOnUiThread { loadConversations() }
                    }
                }
            }
        }
    }


    // ---------------------------------------------------------------------------------------
    // Seznam
    // ---------------------------------------------------------------------------------------

    private fun getOrCreateConversationsAdapter(): ConversationsAdapter {
        var currAdapter = binding.conversationsList.adapter
        if (currAdapter == null) {
            hideKeyboard()
            currAdapter = ConversationsAdapter(
                activity = this,
                recyclerView = binding.conversationsList,
                onRefresh = { /* zatím není co obnovovat */ },
                itemClick = { handleConversationClick(it) }
            )

            binding.conversationsList.adapter = currAdapter
            if (areSystemAnimationsEnabled) {
                binding.conversationsList.scheduleLayoutAnimation()
            }
        }
        return currAdapter as ConversationsAdapter
    }

    private fun setupConversations(conversations: ArrayList<Conversation>) {
        // jen chronologicky (nejnovější nahoře) – podle toho adaptér vkládá datumové hlavičky
        val sortedConversations = ArrayList(conversations.sortedByDescending { it.date })

        showOrHideProgress(false)
        showOrHidePlaceholder(conversations.isEmpty())

        try {
            getOrCreateConversationsAdapter().apply {
                updateConversations(sortedConversations) {
                    showOrHidePlaceholder(currentList.isEmpty())
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun showOrHideProgress(show: Boolean) {
        if (show) {
            binding.conversationsProgressBar.show()
            binding.noConversationsPlaceholder.beVisible()
            binding.noConversationsPlaceholder.text = getString(R.string.loading_messages)
        } else {
            binding.conversationsProgressBar.hide()
            binding.noConversationsPlaceholder.beGone()
        }
    }

    private fun showOrHidePlaceholder(show: Boolean) {
        if (show) binding.scrollIndicator.visibility = View.INVISIBLE
        binding.noConversationsPlaceholder.beVisibleIf(show)
        binding.noConversationsPlaceholder.text = getString(R.string.no_conversations_found)
        binding.noConversationsPlaceholder2.beVisibleIf(show)
    }

    // ---------------------------------------------------------------------------------------
    // Scroll indikátor (stejná logika jako v RecentsFragment)
    // ---------------------------------------------------------------------------------------

    // View je v XML 32dp široký kvůli touch ploše, vizuál je InsetDrawable = tenký 4dp pruh
    // 4dp od pravého okraje (32 - 24 left inset - 4 right inset).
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
        val recycler = binding.conversationsList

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

                val fraction = offset / (range - extent) // 0.0 – 1.0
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

    // ---------------------------------------------------------------------------------------
    // Akce
    // ---------------------------------------------------------------------------------------

    private fun handleConversationClick(any: Any) {
        val conversation = any as Conversation
        Intent(this, ThreadActivity::class.java).apply {
            putExtra(THREAD_ID, conversation.threadId)
            putExtra(THREAD_TITLE, conversation.title)
            startActivity(this)
        }
    }

    private fun launchNewConversation() {
        hideKeyboard()
        // TODO: původně NewConversationActivity
    }
}
