package cz.mts.phone.activities

import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import cz.mts.base.activities.BaseSimpleActivity
import cz.mts.base.dialogs.ConfirmationDialog
import cz.mts.base.extensions.*
import cz.mts.base.helpers.*
import cz.mts.base.models.BlockedNumber
import cz.mts.phone.R
import cz.mts.phone.activities.mtsGlobalAll.showMyAlertDialog
import cz.mts.phone.adapters.BlockedNumbersAdapter
import cz.mts.phone.databinding.ActivityManageBlockedNumbersBinding
import cz.mts.phone.dialogs.AddOrEditBlockedNumberDialog
import cz.mts.phone.dialogs.ReportedNumbersDialog
import cz.mts.phone.helpers.BlockedNumbersImportExportHelper

class ManageBlockedNumbersActivity : BaseSimpleActivity() {

    override var customNavBarLightIcons: Boolean? = null

    companion object {
        const val EXTRA_ACTION = "extra_action"
        const val ACTION_IMPORT = "action_import"
        const val ACTION_EXPORT = "action_export"
        private const val STATE_FILTER_QUERY = "blocked_numbers_filter_query"

        fun createImportIntent(context: Context) =
            Intent(context, ManageBlockedNumbersActivity::class.java).apply {
                putExtra(EXTRA_ACTION, ACTION_IMPORT)
            }

        fun createExportIntent(context: Context) =
            Intent(context, ManageBlockedNumbersActivity::class.java).apply {
                putExtra(EXTRA_ACTION, ACTION_EXPORT)
            }
    }

    private val binding by viewBinding(ActivityManageBlockedNumbersBinding::inflate)

    private val config by lazy { baseConfig }

    // config.appId.startsWith(MY_APP_NAME_GOOGLE_ID) se nemění za běhu, stačí spočítat jednou
    private val isDialer by lazy { config.appId.startsWith(MY_APP_NAME_GOOGLE_ID) }

    private var callerIdRequestAttempted = true

    private var adapter: BlockedNumbersAdapter? = null
    private var blockedNumbers: List<BlockedNumber> = emptyList()
    private var visibleBlockedNumbers: List<BlockedNumber> = emptyList()
    private var filterQuery = ""

    private val importExportHelper = BlockedNumbersImportExportHelper(this) { updateBlockedNumbers() }

    override fun getAppIconIDs() = intent.getIntegerArrayListExtra(APP_ICON_IDS) ?: ArrayList()
    override fun getAppLauncherName() = intent.getStringExtra(APP_LAUNCHER_NAME) ?: ""
    override fun getRepositoryName() = null

    // ─── Lifecycle ────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        callerIdRequestAttempted = true
        filterQuery = savedInstanceState?.getString(STATE_FILTER_QUERY).orEmpty()

        binding.apply {
            setupEdgeToEdge(padBottomSystem = listOf(manageBlockedNumbersList))
            setupMaterialScrollListener(manageBlockedNumbersList, manageBlockedNumbersAppbar)
        }

        setupToolbar()
        setupSwitches()
        setupRecycler()
        updateTextColors(binding.manageBlockedNumbersSwitchesHolder)
        //binding.manageBlockedNumbersSwitchesHolder.setupViewBackground(this)
        binding.manageBlockedNumbersSwitchesHolder.setBackgroundColor(getProperBackgroundColor())

        // placeholderHolder není potomkem switchesHolder, takže mu updateTextColors() výše nic nenastaví
        binding.manageBlockedNumbersPlaceholder.setTextColor(getProperTextColor())

        updateBlockedNumbers(true)

        if (savedInstanceState == null) {          // jen při prvním vytvoření, ne po rotaci
            when (intent.getStringExtra(EXTRA_ACTION)) {
                ACTION_IMPORT -> importExportHelper.tryImportBlockedNumbers()
                ACTION_EXPORT -> importExportHelper.tryExportBlockedNumbers()
            }
        }

        callerIdRequestAttempted = false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_FILTER_QUERY, filterQuery)
    }

    override fun onResume() {
        customNavBarLightIcons = isLightBackground(getProperBackgroundColor())
        super.onResume()
        setupTopAppBarWithBackHandling()

        // isDefaultDialer / stav callfilter appky se mohl od posledního onResume změnit
        // (uživatel se mohl vrátit ze systémového dialogu nebo z Obchodu Play)
        binding.manageBlockedNumbersCheckSpamSwitch.isChecked = isCheckSpamAppInstalled()
        val isBlockingChecked = binding.manageBlockedNumbersBlockHiddenSwitch.isChecked
                                || binding.manageBlockedNumbersBlockUnknownSwitch.isChecked
                                || getBlockedNumbers().isNotEmpty()
        onCheckedSetCallerIdAsDefault(isBlockingChecked)

        updateUiState()
    }

    // ─── Zpět: bez role CALL_SCREENING se blokování nesmí opustit ──────────────

    /**
     * Šipka zpět jde přes onBackPressedCompat(), stejně jako v RecordedFilesActivity.
     * Systémové "zpět" jde stejnou cestou přes onBackPressedDispatcher v BaseSimpleActivity.
     * Volej tímhle, ne přímo setupTopAppBar().
     */
    private fun setupTopAppBarWithBackHandling() {
        setupTopAppBar(
            topAppBar = binding.manageBlockedNumbersAppbar,
            navigationIcon = NavigationIcon.Arrow,
            onNavigationClick = {
                if (!onBackPressedCompat()) {
                    finish()
                }
            }
        )
    }

    /**
     * true = zpět jsme zachytili (zobrazen dialog), false = nech systém activity zavřít.
     * Po OK se požádá o roli CALL_SCREENING; po zrušení dialogu uživatel v activity zůstane
     * a při dalším "zpět" se dialog ukáže znovu, dokud podmínky platí.
     */
    override fun onBackPressedCompat(): Boolean {
        if (!mustBeCallScreeningApp()) return false

        showMyAlertDialog(
            context = this,
            sMyText = getString(R.string.error_default_app_mts),
            sMyTitle = "",
            bShowTitle = false,
            iButtonText = 0
        ) { setDefaultCallerIdApp() }
        return true
    }

    /** Stejná podmínka jako v MainActivity, rozšířená o jakékoli blokované číslo (včetně masek). */
    private fun mustBeCallScreeningApp(): Boolean {
        if (!isQPlus() || !isDialer) return false
        if (isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) return false
        if (!isDefaultDialer()) return false
        // defenzivně: když zařízení roli nenabízí, nesmí uživatele zamknout v activity
        if (roleManagerBase?.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) != true) return false

        return config.blockUnknownNumbers || config.blockHiddenNumbers || hasAnyBlockedNumber()
    }

    // ─── Toolbar (nahoře) ───────────────────────────────────────────────────────

    private fun setupToolbar() {
        binding.manageBlockedNumbersToolbar.apply {
            inflateMenu(R.menu.menu_manage_blocked_numbers)

            val colorizerEnabled = config.usePopupMenuColorizer && !isDynamicTheme()
            if (colorizerEnabled) {
                PopupMenuColorizer.colorizeTitles(menu, config.popupMenuTextColor)
                PopupMenuColorizer.attachOverflowColorHook(
                    toolbar = this,
                    context = this@ManageBlockedNumbersActivity,
                    getTextColor = { config.popupMenuTextColor },
                    getBackgroundColor = { config.popupMenuBackgroundColor },
                    isColoringEnabled = { colorizerEnabled },
                    isDebugEnabled = { DebugFlag.isDebugMode() }
                )
            }

            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.add_a_blocked_number -> openAddBlockedNumberDialog(null)
                    R.id.filter_blocked_numbers -> openFilterBlockedNumbersDialog()
                    R.id.import_blocked_numbers -> importExportHelper.tryImportBlockedNumbers()
                    R.id.export_blocked_numbers -> importExportHelper.tryExportBlockedNumbers()
                    R.id.reported_spam_numbers -> ReportedNumbersDialog(this@ManageBlockedNumbersActivity)
                    else -> return@setOnMenuItemClickListener false
                }
                true
            }
        }
    }

    // ─── Tři přepínače (block unknown / hidden / check spam) ───────────────────

    private fun setupSwitches() {
        binding.apply {
            manageBlockedNumbersBlockUnknownLabel.setText(
                if (isDialer) R.string.block_unknown_calls else R.string.block_unknown_messages
            )
            manageBlockedNumbersBlockHiddenLabel.setText(
                if (isDialer) R.string.block_hidden_calls else R.string.block_hidden_messages
            )
            manageBlockedNumbersCheckSpamLabel.setText(
                if (isDialer) R.string.callfilter_info else R.string.block_hidden_messages
            )

            manageBlockedNumbersBlockUnknownSwitch.isChecked = config.blockUnknownNumbers
            manageBlockedNumbersBlockHiddenSwitch.isChecked = config.blockHiddenNumbers
            manageBlockedNumbersCheckSpamSwitch.isChecked = isCheckSpamAppInstalled()

            manageBlockedNumbersBlockUnknownHolder.setOnClickListener {
                manageBlockedNumbersBlockUnknownSwitch.toggle()
            }
            manageBlockedNumbersBlockHiddenHolder.setOnClickListener {
                manageBlockedNumbersBlockHiddenSwitch.toggle()
            }
            manageBlockedNumbersCheckSpamHolder.setOnClickListener {
                // read-only ve stavu ON – deaktivace jde jen přes reálný stav appky (viz onResume)
                if (!manageBlockedNumbersCheckSpamSwitch.isChecked) {
                    manageBlockedNumbersCheckSpamSwitch.toggle()
                }
            }

            manageBlockedNumbersBlockUnknownSwitch.setOnCheckedChangeListener { _, isChecked ->
                config.blockUnknownNumbers = isChecked
                callerIdRequestAttempted = false
                onCheckedSetCallerIdAsDefault(isChecked)
            }
            manageBlockedNumbersBlockHiddenSwitch.setOnCheckedChangeListener { _, isChecked ->
                config.blockHiddenNumbers = isChecked
                callerIdRequestAttempted = false
                onCheckedSetCallerIdAsDefault(isChecked)
            }
            manageBlockedNumbersCheckSpamSwitch.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked && !isCheckSpamAppInstalled()) {
                    try {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/martintobola-cz/czmtsphone/issues/11"))
                        )
                    } catch (_: ActivityNotFoundException) {
                        // Zařízení nemá žádný prohlížeč – tiché ignorování
                    }
                    // appka pořád není nainstalovaná -> switch se nesmí "zaseknout" na ON
                    manageBlockedNumbersCheckSpamSwitch.isChecked = false
                }
            }
        }
    }

    private fun isCheckSpamAppInstalled() =
        isAppInstalled("callfilter.app") || isAppInstalled("cz.mts.callfilter")

    // ─── Recycler / adapter ─────────────────────────────────────────────────────

    private fun setupRecycler() {
        adapter = BlockedNumbersAdapter(
            activity = this,
            recyclerView = binding.manageBlockedNumbersList,
            itemClick = { openAddBlockedNumberDialog(it as BlockedNumber) },
            itemDelete = { updateBlockedNumbers() }
        )
        binding.manageBlockedNumbersList.adapter = adapter
    }

    private fun openAddBlockedNumberDialog(blockedNumber: BlockedNumber?) {
        AddOrEditBlockedNumberDialog(
            activity = this,
            blockedNumber = blockedNumber,
            onDelete = { numberToDelete ->
                ConfirmationDialog(this, getString(R.string.remove_confirmation)) {
                    ensureBackgroundThread {
                        // mazat uložený text, ne případně přepsaný obsah pole
                        val success = deleteBlockedNumber(numberToDelete)
                        runOnUiThread {
                            if (!success) toast(R.string.unblock_number_fail)
                            updateBlockedNumbers()
                        }
                    }
                }
            },
            onSave = { newNumber -> saveBlockedNumber(blockedNumber?.number, newNumber) }
        )
    }

    private fun saveBlockedNumber(oldNumber: String?, value: String) {
        if (value == oldNumber) return

        ensureBackgroundThread {
            // nejdřív přidat, staré smazat jen po úspěchu (provider nemá update)
            if (addBlockedNumber(value) && oldNumber != null) {
                if (!deleteBlockedNumber(oldNumber)) toast(R.string.unblock_number_fail)
            }
            runOnUiThread { updateBlockedNumbers(false) }
        }
    }

    private fun openFilterBlockedNumbersDialog() {
        AddOrEditBlockedNumberDialog.showFilter(this, filterQuery) { query ->
            filterQuery = query.trim()
            applyBlockedNumbersFilter()
            binding.manageBlockedNumbersList.scrollToPosition(0)
        }
    }

    private fun applyBlockedNumbersFilter() {
        val query = filterQuery
        visibleBlockedNumbers = if (query.isBlank()) {
            blockedNumbers
        } else {
            blockedNumbers.filter { item ->
                item.number.contains(query, ignoreCase = true) ||
                    item.normalizedNumber.contains(query, ignoreCase = true) ||
                    item.numberToCompare.contains(query, ignoreCase = true) ||
                    item.contactName?.contains(query, ignoreCase = true) == true
            }
        }
        adapter?.updateItems(visibleBlockedNumbers)
        updateUiState()
    }

    private fun updateUiState() {
        val hasPermission = isDefaultDialer()
        binding.apply {
            manageBlockedNumbersSwitchesHolder.beVisibleIf(hasPermission)

            when {
                !hasPermission -> {
                    manageBlockedNumbersList.beGone()
                    manageBlockedNumbersPlaceholderHolder.beVisible()
                    manageBlockedNumbersPlaceholder.setText(R.string.must_make_default_dialer)
                    manageBlockedNumbersPlaceholderButton.setText(R.string.set_as_default)
                    manageBlockedNumbersPlaceholderButton.setTextColor(getProperPrimaryColor())
                    manageBlockedNumbersPlaceholderButton.setOnClickListener { maybeSetDefaultCallerIdApp() }
                }

                filterQuery.isNotBlank() && visibleBlockedNumbers.isEmpty() -> {
                    manageBlockedNumbersList.beGone()
                    manageBlockedNumbersPlaceholderHolder.beVisible()

                    val text = getString(R.string.blocked_numbers_no_filter_results, filterQuery)
                    val spannable = SpannableString(text)

                    val start = text.indexOf(filterQuery)
                    if (start >= 0) {
                        spannable.setSpan(
                            StyleSpan(Typeface.BOLD),
                            start,
                            start + filterQuery.length,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }

                    manageBlockedNumbersPlaceholder.text = spannable

                    manageBlockedNumbersPlaceholderButton.setText(R.string.clear_blocked_numbers_filter)
                    manageBlockedNumbersPlaceholderButton.setTextColor(getProperPrimaryColor())
                    manageBlockedNumbersPlaceholderButton.setOnClickListener {
                        filterQuery = ""
                        applyBlockedNumbersFilter()
                    }
                }

                blockedNumbers.isEmpty() -> {
                    manageBlockedNumbersList.beGone()
                    manageBlockedNumbersPlaceholderHolder.beVisible()
                    manageBlockedNumbersPlaceholder.setText(R.string.not_blocking_anyone)
                    manageBlockedNumbersPlaceholderButton.setText(R.string.add_a_blocked_number)
                    manageBlockedNumbersPlaceholderButton.setTextColor(getProperPrimaryColor())
                    manageBlockedNumbersPlaceholderButton.setOnClickListener { openAddBlockedNumberDialog(null) }
                }

                else -> {
                    manageBlockedNumbersPlaceholderHolder.beGone()
                    manageBlockedNumbersList.beVisible()
                }
            }
        }
    }

    // ─── Blokovaná čísla – načtení / refresh ───────────────────────────────────

    private fun updateBlockedNumbers(bOnCreate : Boolean = true) {
        ensureBackgroundThread {
            application.getBlockedNumbersWithContact { list ->
                runOnUiThread {

                    blockedNumbers = list
                    applyBlockedNumbersFilter()

                    if (list.isNotEmpty())  {
                        callerIdRequestAttempted = bOnCreate
                        maybeSetDefaultCallerIdApp()
                    }
                }
            }
        }
    }


    private fun onCheckedSetCallerIdAsDefault(isChecked: Boolean) {
        if (isChecked) maybeSetDefaultCallerIdApp()
    }

    private fun maybeSetDefaultCallerIdApp() {
        if (callerIdRequestAttempted) return
        if (isQPlus() && baseConfig.appId.startsWith(MY_APP_NAME_GOOGLE_ID)) {
            callerIdRequestAttempted = true
            setDefaultCallerIdApp()
        }
    }
}
