package cz.mts.phone.activities

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.StyleSpan
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import cz.mts.base.dialogs.ConfirmationAdvancedDialog
import cz.mts.base.dialogs.ConfirmationNeutralDialog
import cz.mts.base.extensions.*
import cz.mts.base.helpers.DebugFlag
import cz.mts.base.helpers.NavigationIcon
import cz.mts.base.helpers.SAVE_DISCARD_PROMPT_INTERVAL
import cz.mts.phone.R
import cz.mts.phone.databinding.ActivityShizukuAuthKeyBinding
import cz.mts.phone.databinding.ItemAuthKeyStatusBinding
import cz.mts.phone.recorder.ShizukuAuthKeyStore
import cz.mts.phone.recorder.ShizukuConnectionManager
import cz.mts.phone.recorder.scrcpy.ScrcpyConfig
import cz.mts.phone.recorder.scrcpy.ServerExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ShizukuAuthKeyActivity : SimpleActivity() {

    override var customNavBarLightIcons: Boolean? = null

    private var lastSavePromptTS = 0L
    private var isTestingConnection = false

    /** True, jakmile je scrcpy-server k dispozici (v APK nebo naimportovaný uživatelem). */
    private var serverReady = false

    /** Běžící kontrola scrcpy-serveru, aby šla zrušit při přepnutí switche. */
    private var serverCheckJob: Job? = null

    /** Odložené otevření logu po neúspěšné autorizaci. */
    private var openLogJob: Job? = null

    private val useScrcpy: Boolean
        get() = binding.authKeyUseScrcpySwitch.isChecked

    /** Je rozbalený zbytek informačního textu? */
    private var isInfoExpanded = false

    /** Má informační text víc než dva odstavce (tj. má smysl zobrazovat rozbalovací šipku)? */
    private var hasMoreInfo = false

    private val binding by viewBinding(ActivityShizukuAuthKeyBinding::inflate)

    private val pickServer = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        // Po recreate aktivity může běžet kontrola, která by přes import otevřela další dialog.
        serverCheckJob?.cancel()
        if (uri == null) {
            onServerMissing()
            return@registerForActivityResult
        }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                ServerExtractor.importFromUri(
                    this@ShizukuAuthKeyActivity,
                    uri
                )
            }
            when (result) {
                is ServerExtractor.ImportResult.Success -> {
                    toast(R.string.scrcpy_sucess)
                    onServerReady()
                }
                is ServerExtractor.ImportResult.HashMismatch -> {
                    toast(R.string.scrcpy_error)
                    showScrcpyMissingDialog()
                }
                is ServerExtractor.ImportResult.Error -> {
                    toast("Error: ${result.cause.message}")
                    onServerMissing()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        binding.apply {
            setupEdgeToEdge(padBottomSystem = listOf(authKeyNestedScrollview))
            setupMaterialScrollListener(authKeyNestedScrollview, authKeyAppbar)
        }

        setResult(RESULT_CANCELED)

        setupTexts()
        prefillLastKey()
        prefillUseScrcpy()
        setupOptionsMenu()
        setupListeners()
        updateInputVisibility(false)
        refreshMenuItems()
    }

    override fun onResume() {
        customNavBarLightIcons = isLightBackground(getProperBackgroundColor())
        super.onResume()
        setupTopAppBarWithBackPrompt()
        updateTextColors(binding.authKeyHolder)
        updateTopBarColors(binding.authKeyAppbar, getRequiredTopBarColor())

        binding.authKeyInfoText.setLinkTextColor(getProperPrimaryColor())
        binding.authKeyInfoMore.setLinkTextColor(getProperPrimaryColor())
        binding.authKeyInfoChevron.applyColorFilter(getProperTextColor())

        // Uživatel se mohl vrátit z nastavení baterie / stažení scrcpy-serveru.
        refreshStatus()
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        // Switche si Android obnoví sám, zbytek UI je potřeba dorovnat podle nich.
        applyAgreeState()
    }

    /**
     * Wrapper kolem setupTopAppBar, co zapojí promptSaveDiscard logiku na šipku zpět –
     * stejně jako v CustomizationActivity. Volej tímhle, ne přímo setupTopAppBar().
     */
    private fun setupTopAppBarWithBackPrompt() {
        setupTopAppBar(
            topAppBar = binding.authKeyAppbar,
            navigationIcon = NavigationIcon.Arrow,
            onNavigationClick = {
                if (!onBackPressedCompat()) {
                    finish()
                }
            }
        )
    }

    override fun onBackPressedCompat(): Boolean {
        return if (canSave() && System.currentTimeMillis() - lastSavePromptTS > SAVE_DISCARD_PROMPT_INTERVAL) {
            promptSaveDiscard()
            true
        } else {
            false
        }
    }

    private fun promptSaveDiscard() {
        lastSavePromptTS = System.currentTimeMillis()
        ConfirmationAdvancedDialog(
            activity = this,
            message = "",
            messageId = R.string.save_before_closing,
            positive = R.string.save,
            negative = R.string.discard
        ) {
            if (it) {
                onSaveClick()
            } else {
                finish()
            }
        }
    }

    // --- Informační text: 2 odstavce + rozbalení zbytku, odkazy klikací ---

    private fun setupTexts() {
        val full = getString(R.string.call_recording_info).trim()

        // Odstavce dělíme prázdným řádkem; když ho text nemá, tak aspoň koncem řádku.
        val separator = if (BLANK_LINE.containsMatchIn(full)) BLANK_LINE else Regex("\\n")
        val paragraphs = full.split(separator).map { it.trim() }.filter { it.isNotEmpty() }

        val firstParagraphLength = paragraphs.firstOrNull()?.length ?: 0

        val intro = paragraphs.take(VISIBLE_PARAGRAPHS).joinToString("\n\n")
        val rest = paragraphs.drop(VISIBLE_PARAGRAPHS).joinToString("\n\n")
        hasMoreInfo = rest.isNotEmpty()

        binding.apply {
            authKeyInfoText.text = buildLinkedText(intro, boldUntil = firstParagraphLength)
            authKeyInfoText.movementMethod = LinkMovementMethod.getInstance()

            authKeyInfoMore.text = buildLinkedText(rest)
            authKeyInfoMore.movementMethod = LinkMovementMethod.getInstance()

            authKeyInfoToggle.beVisibleIf(hasMoreInfo)
            authKeyInfoToggle.setOnClickListener {
                isInfoExpanded = !isInfoExpanded
                applyInfoExpanded(animate = true)
            }
        }
        applyInfoExpanded(animate = false)
    }

    private fun applyInfoExpanded(animate: Boolean) {
        binding.apply {
            authKeyInfoMore.beVisibleIf(hasMoreInfo && isInfoExpanded)
            authKeyInfoToggleLabel.setText(
                if (isInfoExpanded) R.string.auth_key_info_read_less else R.string.auth_key_info_read_more
            )
            val rotation = if (isInfoExpanded) 180f else 0f
            if (animate) {
                authKeyInfoChevron.animate().rotation(rotation).setDuration(150).start()
            } else {
                authKeyInfoChevron.rotation = rotation
            }
        }
    }

    /** Každé http(s):// v textu se stane klikacím a otevře se přes [openUrl]. */
    private fun buildLinkedText(text: String, boldUntil: Int = 0): CharSequence {
        val builder = SpannableStringBuilder(text)
        if (boldUntil > 0) {
            builder.setSpan(
                StyleSpan(Typeface.BOLD),
                0,
                boldUntil.coerceAtMost(text.length),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        URL_REGEX.findAll(text).forEach { match ->
            // Interpunkce na konci věty k odkazu nepatří.
            val url = match.value.trimEnd('.', ',', ')', ';', ':', '!', '?')
            if (url.isEmpty()) return@forEach
            val start = match.range.first
            builder.setSpan(
                object : ClickableSpan() {
                    override fun onClick(widget: View) {
                        openUrl(url)
                    }
                },
                start,
                start + url.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return builder
    }

    // ať uživatel nemusí klíč pokaždé přepisovat znovu, jen switch zapnout a uložit
    private fun prefillLastKey() {
        val lastKey = ShizukuAuthKeyStore.getAuthKey(this)
        if (!lastKey.isNullOrBlank()) {
            binding.authKeyEditText.setText(lastKey)
        }
    }

    private fun prefillUseScrcpy() {
        binding.authKeyUseScrcpySwitch.isChecked = ShizukuAuthKeyStore.getUseScrcpy(this)
    }

    private fun setupOptionsMenu() {
        binding.authKeyToolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.save -> {
                    onSaveClick()
                    true
                }
                else -> false
            }
        }
    }

    private fun refreshMenuItems() {
        binding.authKeyToolbar.menu.findItem(R.id.save).apply {
            isVisible = canSave()
            isEnabled = !isTestingConnection
        }
    }

    private fun setupListeners() {
        binding.apply {
            authKeyAgreeHolder.setOnClickListener {
                authKeyAgreeSwitch.toggle()
                applyAgreeState()
            }

            // Uloží se až spolu s klíčem v onSaveClick().
            authKeyUseScrcpyHolder.setOnClickListener {
                authKeyUseScrcpySwitch.toggle()
                applyScrcpyMode()
            }

            authKeyEditText.addTextChangedListener {
                refreshMenuItems()
            }

            // Klepnutí na status: baterie -> nastavení Shizuku, scrcpy-server -> dialog pro import.
            statusBattery.root.setOnClickListener { openShizukuAppSettings() }
            statusScrcpy.root.setOnClickListener {
                if (useScrcpy && !serverReady) showScrcpyMissingDialog()
            }
        }
    }

    private fun canSave(): Boolean =
        !isTestingConnection && (!useScrcpy || serverReady) &&
            binding.authKeyAgreeSwitch.isChecked && !binding.authKeyEditText.text.isNullOrBlank()

    private fun updateInputVisibility(visible: Boolean) {
        binding.authKeyInputHolder.beVisibleIf(visible)
        if (visible) {
            binding.authKeyEditText.requestFocus()
        }
    }

    private fun applyAgreeState() {
        updateInputVisibility(binding.authKeyAgreeSwitch.isChecked)
        applyScrcpyMode()
    }

    /** Srovná stav podle obou switchů; scrcpy-server se kontroluje jen když jsou oba ON. */
    private fun applyScrcpyMode() {
        serverCheckJob?.cancel()
        serverReady = false
        refreshStatus()
        refreshMenuItems()
        if (binding.authKeyAgreeSwitch.isChecked && useScrcpy) {
            checkScrcpyServer()
        }
    }

    // --- Statusy: Shizuku / baterie / scrcpy-server ---

    private fun refreshStatus() {
        // Shizuku se počítá jako nainstalovaný jen když umí START/STOP automation intenty (fork).
        // Oficiální Shizuku se musí spouštět ručně, takže pro nahrávání hovorů je jako nenainstalovaný.
        val shizukuOk = ShizukuConnectionManager.isInstalled(this) &&
            ShizukuConnectionManager.supportsAutomationIntents(this)
        val batteryOk = shizukuOk && isShizukuBatteryUnrestricted()

        setStatus(
            binding.statusShizuku,
            getString(R.string.auth_key_status_shizuku),
            shizukuOk,
            if (shizukuOk) R.string.auth_key_value_installed else R.string.auth_key_value_missing
        )
        setStatus(
            binding.statusBattery,
            getString(R.string.auth_key_status_battery),
            batteryOk,
            when {
                !shizukuOk -> R.string.auth_key_value_missing
                batteryOk -> R.string.auth_key_value_battery_unrestricted
                else -> R.string.auth_key_value_battery_optimized
            }
        )

        binding.statusScrcpy.root.beVisibleIf(useScrcpy)
        if (!useScrcpy) return

        lifecycleScope.launch {
            val scrcpyOk = withContext(Dispatchers.IO) {
                ServerExtractor.isServerAvailableNoHashControl(this@ShizukuAuthKeyActivity)
            }
            setStatus(
                binding.statusScrcpy,
                getString(R.string.auth_key_status_scrcpy, ScrcpyConfig.SCRCPY_VERSION),
                scrcpyOk,
                if (scrcpyOk) R.string.auth_key_value_installed else R.string.auth_key_value_scrcpy_missing
            )
        }
    }

    private fun setStatus(row: ItemAuthKeyStatusBinding, label: String, ok: Boolean, valueRes: Int) {
        val color = getColor(
            if (ok) cz.mts.base.R.color.md_green_600 else cz.mts.base.R.color.md_amber_700
        )
        row.statusIcon.setImageResource(
            if (ok) R.drawable.ic_check_circle_vector else R.drawable.ic_warning_vector
        )
        row.statusIcon.applyColorFilter(color)
        row.statusLabel.text = label
        row.statusLabel.setTextColor(getProperTextColor())
        row.statusValue.text = getString(valueRes)
        row.statusValue.setTextColor(if (ok) getProperTextColor() else color)
        row.root.contentDescription = "$label: ${getString(valueRes)}"
    }

    private fun isShizukuBatteryUnrestricted(): Boolean {
        val packageName = ShizukuConnectionManager.getManagerPackageName(this) ?: return false
        return runCatching {
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        }.getOrDefault(false)
    }

    /** Otevře info o aplikaci Shizuku, kde jde baterii nastavit na "Bez omezení". */
    private fun openShizukuAppSettings() {
        val packageName = ShizukuConnectionManager.getManagerPackageName(this)
        if (packageName == null) {
            toast(R.string.auth_key_value_missing)
            return
        }
        startActivitySafely(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        )
    }

    // --- scrcpy-server: kontrola a import ---

    private fun checkScrcpyServer() {
        serverCheckJob?.cancel()
        serverCheckJob = lifecycleScope.launch {
            val ready = withContext(Dispatchers.IO) {
                ServerExtractor.isServerAvailable(
                    this@ShizukuAuthKeyActivity,
                )
            }
            if (DebugFlag.isDebugMode()) showScrcpyMissingDialog()
            else {if (ready) onServerReady() else showScrcpyMissingDialog()}
        }
    }

    private fun onServerReady() {
        serverReady = true
        updateInputVisibility(true)
        refreshStatus()
        refreshMenuItems()
    }

    /**
     * scrcpy-server chybí a uživatel ho nepřidal. Switch zůstává zapnutý a editbox se statusy je vidět
     * (scrcpy-server je tam červený/s vykřičníkem), jen se nedá uložit. Klepnutím na status jde dialog otevřít znovu.
     */
    private fun onServerMissing() {
        serverReady = false
        refreshStatus()
        refreshMenuItems()
    }

    private fun showScrcpyMissingDialog() {
        ConfirmationNeutralDialog(
            activity = this,
            message = getString(R.string.scrcpy_missing_message, ScrcpyConfig.SCRCPY_VERSION),
            dialogTitle = getString(R.string.scrcpy_missing_title),
            positive = R.string.scrcpy_pick_file,
            neutral = R.string.scrcpy_download,
            negative = R.string.cancel,
            cancelOnTouchOutside = false,
            onNeutral = { openUrl(ScrcpyConfig.SERVER_DOWNLOAD_URL) },
            onNegative = { onServerMissing() },
            onPositive = { pickServer.launch(arrayOf("*/*")) }
        )
    }

    private fun openUrl(url: String) =
        startActivitySafely(Intent(Intent.ACTION_VIEW, url.toUri()))

    private fun startActivitySafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            toast("No app found to handle this action")
        }
    }

    // --- uložení klíče ---

    private fun onSaveClick() {
        if (!canSave()) return

        val key = binding.authKeyEditText.text?.toString()?.trim().orEmpty()
        // Hodnota platná v okamžiku uložení (switch jde během testu spojení ještě přepnout).
        val saveUseScrcpy = useScrcpy

        openLogJob?.cancel() // nový pokus ruší log čekající z předchozího
        isTestingConnection = true
        refreshMenuItems()
        binding.progressIndicatorSettings.beVisible()

        lifecycleScope.launch {
            val result = ShizukuConnectionManager.testConnection(this@ShizukuAuthKeyActivity, key)

            isTestingConnection = false
            refreshMenuItems()
            binding.progressIndicatorSettings.beGone()

            result.onSuccess {
                try {
                    ShizukuAuthKeyStore.setUseScrcpy(this@ShizukuAuthKeyActivity, saveUseScrcpy)
                    ShizukuAuthKeyStore.setAuthKey(this@ShizukuAuthKeyActivity, key)
                    toast(R.string.call_recording_key_saved)
                    setResult(RESULT_OK)
                    finish()
                } catch (e: Exception) {
                    val sError = e.message.toString()
                    toast(sError)
                    if (DebugFlag.isDebugMode()) copyToClipboard(sError, false)
                }
            }.onFailure { e ->
                // Klíč se NEUKLÁDÁ a switch v SettingsActivity zůstane vypnutý
                // (finish() se nevolá, RESULT_CANCELED zůstává v platnosti).
                val sError = e.message.toString()
                toast(sError)
                if (DebugFlag.isDebugMode()) copyToClipboard(sError, false)
                openRecorderLog()
            }
        }
    }

    /**
     * Po chvíli (ať jde přečíst toast a naplní se log) otevře Recorded files rovnou s logem;
     * tahle aktivita zůstane pod ní. Když z ní uživatel mezitím odejde, log se neotevře.
     */
    private fun openRecorderLog() {
        openLogJob = lifecycleScope.launch {
            delay(OPEN_LOG_DELAY_MS)
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
            startActivity(
                Intent(this@ShizukuAuthKeyActivity, RecordedFilesActivity::class.java)
                    .putExtra(RecordedFilesActivity.EXTRA_SHOW_LOG, true)
            )
        }
    }

    private companion object {
        const val VISIBLE_PARAGRAPHS = 2
        const val OPEN_LOG_DELAY_MS = 2000L
        val BLANK_LINE = Regex("\\n\\s*\\n")
        val URL_REGEX = Regex("https?://[^\\s<>\"]+")
    }
}
