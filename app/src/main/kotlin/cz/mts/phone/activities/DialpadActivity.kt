package cz.mts.phone.activities

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.*
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.annotation.RequiresApi
import androidx.core.content.res.ResourcesCompat
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import cz.mts.base.extensions.*
import cz.mts.base.helpers.*
import cz.mts.base.helpers.PhoneNumberHelper.normalizeDigitsOnly
import cz.mts.base.models.SpeedDial
import cz.mts.base.models.contacts.Contact
import cz.mts.phone.R
import cz.mts.phone.adapters.ContactsAdapter
import cz.mts.phone.databinding.ActivityDialpadBinding
import cz.mts.phone.extensions.*
import cz.mts.phone.helpers.CacheContacts
import cz.mts.phone.helpers.CallHelper
import cz.mts.phone.helpers.CallHelper.EXTRA_PHONE_NUMBER
import cz.mts.phone.helpers.ToneGeneratorHelper
import kotlinx.coroutines.*
import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt
import cz.mts.base.extensions.baseConfig as config

class DialpadActivity : SimpleActivity() {
    override var customNavBarLightIcons: Boolean? = null

    private val binding by viewBinding(ActivityDialpadBinding::inflate)

    private var allContacts = ArrayList<Contact>()
    private var bAllContactsLoaded = false
    private var indexJob: Job? = null
    private var loadGeneration = 0
    private var loadingContacts = false
    private var indexedSettings: T9Settings? = null
    private var t9Index: List<T9Entry> = emptyList()

    private data class T9Settings(val searchEnabled: Boolean, val enabled: Boolean, val locale: Locale)
    private data class T9Key(val digits: String, val ranges: List<IntRange>) {
        fun match(query: String): List<IntRange> {
            val start = digits.indexOf(query)
            if (query.isEmpty() || start < 0) return emptyList()
            return ranges.subList(start, start + query.length).distinct()
        }
    }
    private data class T9Entry(val contact: Contact, val name: String, val keys: List<T9Key>)
    private data class T9Result(
        val contacts: List<Contact>,
        val highlights: Map<Pair<String, Int>, ContactsAdapter.NameHighlight> = emptyMap()
    )
    private val t9IgnoredChars = "[\\p{P}\\s\\p{Z}]+".toRegex()
    private val hanRegex: Regex? by lazy {
        runCatching { "\\p{script=Han}".toRegex() }.getOrNull()
    }

    private val kanaRegex: Regex? by lazy {
        runCatching {
            "[\\p{script=Hiragana}\\p{script=Katakana}\\u30FC\\uFF70\\uFF9E\\uFF9F]".toRegex()
        }.getOrNull()
    }
    private val extraLatin = mapOf(
        'đ' to '3', 'ø' to '6', 'æ' to '2', 'œ' to '6',
        'ß' to '7', 'ð' to '3', 'þ' to '8', 'ł' to '5', 'ı' to '4'
    )
    private var speedDialValues = ArrayList<SpeedDial>()
    private var toneGeneratorHelper: ToneGeneratorHelper? = null

    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val longPressHandler = Handler(Looper.getMainLooper())
    private val pressedKeys = mutableSetOf<Char>()
    private var bLongClick = false
    private var bLastOutgoingNumber = false
    private var filterJob: Job? = null


    // ── Lokalizace ──────────────────────────────────────────────────────────

    /**
     * Cyrilické rozložení klávesnice. Jediný zdroj pravdy:
     *  - [letters] = písmena zobrazená pod číslicí (velká písmena),
     *  - [charsMap] = T9 mapa znak → číslice, odvozená automaticky z [letters].
     * Popisky kláves a T9 filtrování se tak nemohou rozjet.
     */
    private class CyrillicLayout(val letters: Map<Int, String>) {
        val charsMap: Map<Char, Int> = HashMap<Char, Int>().also { map ->
            letters.forEach { (digit, chars) ->
                chars.forEach { map[it.lowercaseChar()] = digit }
            }
        }
    }

    private val cyrillicLayouts = mapOf( //ruština
        "ru" to CyrillicLayout(
            mapOf(
                2 to "АБВГ",
                3 to "ДЕЁЖЗ",
                4 to "ИЙКЛ",
                5 to "МНОП",
                6 to "РСТУ",
                7 to "ФХЦЧ",
                8 to "ШЩЪЫ",
                9 to "ЬЭЮЯ"
            )
        ),
        "uk" to CyrillicLayout( //ukrajinština
            mapOf(
                2 to "АБВГҐ",
                3 to "ДЕЄЖЗ",
                4 to "ИІЇЙКЛ",
                5 to "МНОП",
                6 to "РСТУ",
                7 to "ФХЦЧ",
                8 to "ШЩ",
                9 to "ЮЯЬ"
            )
        ),
        "sr" to CyrillicLayout( //srbština
            mapOf(
                2 to "АБЦЧЋ",
                3 to "ДЕФЂ",
                4 to "ГХИ",
                5 to "ЈКЛ",
                6 to "МНО",
                7 to "ПЉРСШ",
                8 to "ТУВ",
                9 to "ЊЏЗЖ"
            )
        )
    )

    /** Jazyk prostředků aplikace, nikoli Locale.getDefault(). */
    private var cyrillicLayout: CyrillicLayout? = null

    private fun currentT9Settings() =
        T9Settings(config.searchContactsWhileDialing, config.enableT9dialpad, appLocale())

    private fun resolveCyrillicLayout(locale: Locale): CyrillicLayout? {
        if (locale.language == "sr" && locale.script == "Latn") return null
        return cyrillicLayouts[locale.language]
    }

    // ────────────────────────────────────────────────────────────────────────

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        checkDialIntent(intent)
    }

    @Suppress("LongMethod")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        cyrillicLayout = resolveCyrillicLayout(appLocale())

        binding.apply {
            setupEdgeToEdge(padBottomImeAndSystem = listOf(dialpadList, dialpadHolder))
            setupMaterialScrollListener(dialpadList, dialpadAppbar)
        }

        setupDialpadBackground()
        setupCyrillicLabels()
        setupCharClickListeners()
        setupOptionsMenu()

        speedDialValues = config.getSpeedDialValues()
        toneGeneratorHelper = ToneGeneratorHelper(this, DIALPAD_TONE_LENGTH_MS)

        binding.apply {
            dialpadClearChar.setOnClickListener { clearChar(it) }
            dialpadClearChar.setOnLongClickListener { clearInput(); true }
            dialpadCallButton.setOnClickListener { initCall(dialpadInput.value) }
            dialpadCallButton.setOnLongClickListener { initCallWithSimSelector() }
            dialpadInput.onTextChangeListener { dialpadValueChanged(it) }
            dialpadInput.requestFocus()
            dialpadInput.disableKeyboard()
        }

        // Intent zpracujeme hned; pozdější načtení cache nepřepíše rozepsané číslo.
        checkDialIntent()
        reloadDialpadContacts()

        val primaryColor = getProperPrimaryColor()
        binding.apply {
            val callIcon = resources.getColoredDrawableWithColor(
                drawableId = R.drawable.ic_phone_vector,
                color = primaryColor.getContrastColor()
            )
            dialpadCallButton.setImageDrawable(callIcon)
            dialpadCallButton.background.applyColorFilter(primaryColor)

            letterFastscroller.textColor = getProperTextColor().getColorStateList()
            letterFastscroller.pressedTextColor = primaryColor
            letterFastscrollerThumb.setupWithFastScroller(letterFastscroller)
            letterFastscrollerThumb.textColor = primaryColor.getContrastColor()
            letterFastscrollerThumb.thumbColor = primaryColor.getColorStateList()
        }
    }

    override fun onResume() {
        customNavBarLightIcons = isLightBackground(getProperBackgroundColor())
        super.onResume()
        updateTextColors(binding.dialpadHolder)
        binding.dialpadClearChar.applyColorFilter(getProperTextColor())
        setupTopAppBar(binding.dialpadAppbar, NavigationIcon.Arrow)
        val settings = currentT9Settings()
        cyrillicLayout = resolveCyrillicLayout(settings.locale)
        setupCyrillicLabels()
        if (!loadingContacts && (CacheContacts.bInvalidateCache || indexedSettings != settings)) {
            reloadDialpadContacts()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Uvolnění zdrojů – předejde memory leaku
        toneGeneratorHelper?.stopTone()
        toneGeneratorHelper = null
        longPressHandler.removeCallbacksAndMessages(null)
        filterJob?.cancel()
        indexJob?.cancel()
        loadGeneration++
    }

    // ── Setup helpers ────────────────────────────────────────────────────────

    private fun setupDialpadBackground() {
        binding.dialpadWrapper.apply {
            if (config.hideDialpadNumbers) {
                dialpad1Holder.isVisible = false
                dialpad2Holder.isVisible = false
                dialpad3Holder.isVisible = false
                dialpad4Holder.isVisible = false
                dialpad5Holder.isVisible = false
                dialpad6Holder.isVisible = false
                dialpad7Holder.isVisible = false
                dialpad8Holder.isVisible = false
                dialpad9Holder.isVisible = false
                dialpadPlusHolder.isVisible = true
                dialpad0Holder.visibility = View.INVISIBLE
            }

            arrayOf(
                dialpad0Holder, dialpad1Holder, dialpad2Holder, dialpad3Holder,
                dialpad4Holder, dialpad5Holder, dialpad6Holder, dialpad7Holder,
                dialpad8Holder, dialpad9Holder, dialpadPlusHolder,
                dialpadAsteriskHolder, dialpadHashtagHolder
            ).forEach {
                it.background = ResourcesCompat.getDrawable(resources, R.drawable.pill_background, theme)
                it.background?.alpha = LOWER_ALPHA_INT
            }
        }
    }

    /**
     * Nahradí latinské popisky pod číslicemi cyrilicí podle aktivního rozložení.
     */
    private fun setupCyrillicLabels() {
        val lettersByDigit = cyrillicLayout?.letters ?: mapOf(
            2 to "ABC", 3 to "DEF", 4 to "GHI", 5 to "JKL",
            6 to "MNO", 7 to "PQRS", 8 to "TUV", 9 to "WXYZ"
        )

        binding.dialpadWrapper.apply {
            val digitViews = mapOf(
                2 to dialpad2Letters, 3 to dialpad3Letters,
                4 to dialpad4Letters, 5 to dialpad5Letters,
                6 to dialpad6Letters, 7 to dialpad7Letters,
                8 to dialpad8Letters, 9 to dialpad9Letters
            )

            lettersByDigit.forEach { (digit, letters) ->
                digitViews[digit]?.text = letters  // nahradí latinské ABC (místo append)
            }

            // Cyrilických písmen na klávese je více než latinských – zmenšíme font
            //val fontSize = resources.getDimension(R.dimen.small_text_size)
            //digitViews.values.forEach {
            //    it.setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize)
            //}
        }
    }

    private fun setupCharClickListeners() {
        binding.dialpadWrapper.apply {
            setupCharClick(dialpad1Holder, '1')
            setupCharClick(dialpad2Holder, '2')
            setupCharClick(dialpad3Holder, '3')
            setupCharClick(dialpad4Holder, '4')
            setupCharClick(dialpad5Holder, '5')
            setupCharClick(dialpad6Holder, '6')
            setupCharClick(dialpad7Holder, '7')
            setupCharClick(dialpad8Holder, '8')
            setupCharClick(dialpad9Holder, '9')
            setupCharClick(dialpad0Holder, '0')
            setupCharClick(dialpadPlusHolder, '+', longClickable = false)
            setupCharClick(dialpadAsteriskHolder, '*', longClickable = false)
            setupCharClick(dialpadHashtagHolder, '#', longClickable = false)
        }
    }

    private fun setupOptionsMenu() {
        binding.dialpadToolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.add_number_to_contact -> addNumberToContact()
                R.id.send_message -> sendMessage()
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
    }

    // ── Dialpad logika ───────────────────────────────────────────────────────

    private fun checkDialIntent(intent: Intent = this.intent): String? {
        var cleanedNumber = ""

        val numberMTS = intent.getStringExtra(EXTRA_PHONE_NUMBER)

        if (numberMTS.isNullOrEmpty()) {
            if (
                (intent.action == Intent.ACTION_DIAL ||
                    intent.action == Intent.ACTION_VIEW) &&
                intent.data != null &&
                intent.dataString?.contains("tel:") == true
            ) {
                cleanedNumber = Uri.decode(intent.dataString!!).substringAfter("tel:")
            }
        } else {
            cleanedNumber = normalizeDigitsOnly(
                numberMTS
                    .replace("tel:", "")
                    .replace(" ", "")
                    .replace("%20", "")
                    .replace("%2B", "+")
                    .replace("%3A", "")
                , true) // pokud *# tak s číslem nic nedělá a vrátí ho jak bylo!!!
        }

        return if (cleanedNumber.isNotBlank()) {
            binding.dialpadInput.setText(cleanedNumber)
            binding.dialpadInput.setSelection(cleanedNumber.length)
            cleanedNumber
        } else {
            null
        }
    }


    private fun sendMessage() {
        val number = binding.dialpadInput.value
        if (number.isBlank()) return
        launchSendSMSIntent(number)
    }
    private fun addNumberToContact() {
        val number = binding.dialpadInput.value
        if (number.isBlank()) return

        Intent(Intent.ACTION_INSERT_OR_EDIT).apply {
            type = "vnd.android.cursor.item/contact"
            putExtra(KEY_PHONE, binding.dialpadInput.value)
            addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY)
            addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            launchActivityIntent(this)
        }
    }


    private fun reloadDialpadContacts() {
        val generation = ++loadGeneration
        loadingContacts = true
        filterJob?.cancel()
        indexJob?.cancel()
        bAllContactsLoaded = false
        val settings = currentT9Settings()
        val layout = resolveCyrillicLayout(settings.locale)
        // Vyhledávání kontaktů vypnuto: nic nenačítáme ani neindexujeme.
        if (!settings.searchEnabled) {
            loadingContacts = false
            allContacts = ArrayList()
            t9Index = emptyList()
            indexedSettings = settings
            bAllContactsLoaded = true
            val input = binding.dialpadInput.value
            if (!isSecretCode(input)) dialpadValueChanged(input)
            return
        }
        CacheContacts.getCachedContacts(this) { contacts ->
            runOnUiThread {
                if (isDestroyed || isFinishing || generation != loadGeneration) return@runOnUiThread
                indexJob = lifecycleScope.launch {
                    val (snapshot, index) = withContext(Dispatchers.Default) {
                        val snapshot = ArrayList(contacts.filter { it.phoneNumbers.isNotEmpty() })
                        val index = if (settings.enabled) {
                            try { buildT9Index(snapshot, layout, settings.locale.language) }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) { emptyList() }
                        } else emptyList()
                        snapshot to index
                    }
                    ensureActive()
                    if (generation != loadGeneration) return@launch
                    loadingContacts = false
                    if (currentT9Settings() != settings) {
                        reloadDialpadContacts()
                        return@launch
                    }
                    allContacts = snapshot
                    t9Index = index
                    indexedSettings = settings
                    bAllContactsLoaded = true
                    val input = binding.dialpadInput.value
                    // Neopakovat vykonání tajného kódu po dokončení načítání.
                    if (!isSecretCode(input)) dialpadValueChanged(input)
                }
            }
        }
    }

    private fun isSecretCode(text: String): Boolean =
        text.length > 8 && text.startsWith("*#*#") && text.endsWith("#*#*")

    private fun dialpadValueChanged(text: String) {
        filterJob?.cancel()
        if (isSecretCode(text)) {
            handleSecretCode(text.substring(4, text.length - 4))
            return
        }
        if (!bAllContactsLoaded) return
        val settings = currentT9Settings()
        if (indexedSettings != settings) {
            reloadDialpadContacts()
            return
        }
        (binding.dialpadList.adapter as? ContactsAdapter)?.finishActMode()
        if (!settings.searchEnabled) {
            applyFilteredContacts(emptyList(), text, emptyMap(), false)
            return
        }
        val contacts = allContacts
        val index = t9Index
        filterJob = lifecycleScope.launch {
            val filtered = withContext(Dispatchers.Default) {
                if (settings.enabled) filterContactsT9(text, contacts, index)
                else T9Result(filterContactsNumeric(text, contacts))
            }
            ensureActive()
            applyFilteredContacts(filtered.contacts, text, filtered.highlights, settings.enabled)
        }
    }

    private fun applyFilteredContacts(
        filtered: List<Contact>, text: String,
        highlights: Map<Pair<String, Int>, ContactsAdapter.NameHighlight>, t9Enabled: Boolean
    ) {
        binding.letterFastscroller.setupWithContacts(binding.dialpadList, filtered)

        val existingAdapter = binding.dialpadList.adapter as? ContactsAdapter
        if (existingAdapter != null) {
            existingAdapter.updateItems(filtered, text, if (t9Enabled) highlights else null)
        } else {
            ContactsAdapter(
                activity = this,
                contacts = ArrayList(filtered),
                recyclerView = binding.dialpadList,
                highlightText = text,
                t9Highlights = if (t9Enabled) highlights else null,
                itemClick = {
                    mtsGlobalAll.showNumberPickerDialog(this, it as Contact, -2, onDismiss = { finishDialpadActivity() })
                    clearInputWithDelay()
                },
                profileIconClick = {
                    val contact = it as Contact
                    startContactDetailsIntentID(contact.rawId.toLong(), contact.source)
                }
            ).apply {
                binding.dialpadList.adapter = this
            }
        }

        binding.dialpadPlaceholder.beVisibleIf(filtered.isEmpty() && config.searchContactsWhileDialing)
        binding.dialpadList.beVisibleIf(filtered.isNotEmpty())
        bLongClick = false
    }

    /** Nepodporované znaky ponecháváme jako hranice; mažeme jen mezery a interpunkci. */
    private fun convertNameToT9(name: String, layout: CyrillicLayout?): String {
        val converted = KeypadHelper.convertKeypadLettersToDigits(name.normalizeString())
        return buildString(converted.length) {
            converted.forEach { char ->
                val lower = char.lowercaseChar()
                val digit = layout?.charsMap?.get(lower)
                when {
                    digit != null -> append(digit)
                    extraLatin.containsKey(lower) -> append(extraLatin.getValue(lower))
                    else -> append(char)
                }
            }
        }.replace(t9IgnoredChars, "")
    }

    @RequiresApi(29)
    private object TransliterationApi29 {
        fun createConverter(id: String): (String) -> String {
            val converter = android.icu.text.Transliterator.getInstance(id)
            return { text -> converter.transliterate(text) }
        }
    }

    private fun createTransliterationConverter(language: String): ((String) -> String)? {
        if (Build.VERSION.SDK_INT < 29) return null
        val id = when (language) {
            "zh" -> "Han-Latin"
            "ja" -> "Katakana-Hiragana; Hiragana-Latin"
            else -> return null
        }
        // Dostupnost konkrétního ICU transliterátoru se může lišit podle zařízení.
        return try {
            TransliterationApi29.createConverter(id)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /**
     * Japonský T9 klíč: celé souvislé úseky kana převádíme s kontextem.
     * Např. きゃ -> kya, がっこう -> gakkou. Kanji nepřevádíme.
     * NFKC použijeme pouze na kana (např. ｶﾞ -> ガ), nikoli na celé jméno.
     */
    private fun buildJapaneseKey(
        name: String, layout: CyrillicLayout?, converter: (String) -> String
    ): T9Key {
        val digits = StringBuilder()
        val ranges = ArrayList<IntRange>()
        val iterator = android.icu.text.BreakIterator.getCharacterInstance(Locale.ROOT)
        iterator.setText(name)
        val clusters = ArrayList<IntRange>()
        var start = iterator.first()
        var end = iterator.next()
        while (end != android.icu.text.BreakIterator.DONE) {
            clusters.add(start until end)
            start = end
            end = iterator.next()
        }

        fun append(value: String, range: IntRange) {
            digits.append(value)
            repeat(value.length) { ranges.add(range) }
        }

        fun romanize(from: Int, until: Int): String {
            if (from == until) return ""
            val raw = name.substring(clusters[from].first, clusters[until - 1].last + 1)
            val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
            return converter(normalized).normalizeString().replace(t9IgnoredChars, "")
        }

        fun isKana(index: Int): Boolean {
            val range = clusters[index]
            return kanaRegex?.containsMatchIn(name.substring(range.first, range.last + 1)) == true
        }

        var i = 0
        while (i < clusters.size) {
            if (!isKana(i)) {
                val range = clusters[i++]
                append(convertNameToT9(name.substring(range.first, range.last + 1), layout), range)
                continue
            }

            // Celý souvislý úsek nejdřív transliterujeme bez ztráty kontextu.
            var runEnd = i + 1
            while (runEnd < clusters.size && isKana(runEnd)) runEnd++
            var remaining = romanize(i, runEnd)

            // Najdeme nejkratší bezpečné úseky pro zvýraznění. Rozdělení
            // přijmeme jen tehdy, když nezmění výsledek transliterace.
            // Pokud to nejde (např. kombinovaná slabika), zvýrazníme skupinu.
            while (i < runEnd) {
                var boundary = runEnd
                var prefix = remaining
                var suffix = ""
                // Dlouhé netypické názvy nebudeme kvadraticky rozdělovat.
                if (runEnd - i <= 64) {
                    for (candidate in i + 1 until runEnd) {
                        // Dlouhá samohláska, malé kana a diakritika patří
                        // k předchozímu znaku i tehdy, když se po normalizaci ztratí.
                        val nextRange = clusters[candidate]
                        val next = Normalizer.normalize(
                            name.substring(nextRange.first, nextRange.last + 1),
                            Normalizer.Form.NFKC
                        ).firstOrNull()
                        if (next != null && next in "ー゛゜\u3099\u309Aゝゞヽヾぁぃぅぇぉゃゅょゎァィゥェォャュョヮ") continue
                        val left = romanize(i, candidate)
                        if (left.isEmpty() || !remaining.startsWith(left)) continue
                        val right = romanize(candidate, runEnd)
                        if (right.isNotEmpty() && left + right == remaining) {
                            boundary = candidate
                            prefix = left
                            suffix = right
                            break
                        }
                    }
                }
                val range = clusters[i].first..clusters[boundary - 1].last
                append(convertNameToT9(prefix, layout), range)
                i = boundary
                remaining = suffix
            }
        }
        return T9Key(digits.toString(), ranges)
    }

    // UTF-16 rozsahy celých grafémů, vhodné přímo pro Android spans.
    private fun buildNameKeys(
        name: String, layout: CyrillicLayout?, converter: ((String) -> String)?
    ): List<T9Key> {
        val original = StringBuilder()
        val originalRanges = ArrayList<IntRange>()
        val full = StringBuilder()
        val fullRanges = ArrayList<IntRange>()
        val initials = StringBuilder()
        val initialRanges = ArrayList<IntRange>()
        fun appendKey(target: StringBuilder, ranges: MutableList<IntRange>, value: String, range: IntRange) {
            target.append(value)
            repeat(value.length) { ranges.add(range) }
        }
        val iterator = android.icu.text.BreakIterator.getCharacterInstance(Locale.ROOT)
        iterator.setText(name)
        var start = iterator.first()
        var end = iterator.next()
        var atWordStart = true
        while (end != android.icu.text.BreakIterator.DONE) {
            val cluster = name.substring(start, end)
            val range = start until end
            val plain = convertNameToT9(cluster, layout)
            appendKey(original, originalRanges, plain, range)
            if (converter != null) {
                val isHan = hanRegex?.containsMatchIn(cluster) == true
                val converted = if (isHan) convertNameToT9(converter(cluster), layout) else plain
                appendKey(full, fullRanges, converted, range)
                if (converted.isEmpty()) {
                    atWordStart = true
                } else if (isHan) {
                    appendKey(initials, initialRanges, converted.take(1), range)
                    atWordStart = true
                } else if (converted.any { it !in '0'..'9' }) {
                    // Nepodporované znaky jsou hranice i při hledání iniciál.
                    appendKey(initials, initialRanges, converted, range)
                    atWordStart = true
                } else if (atWordStart) {
                    appendKey(initials, initialRanges, converted.take(1), range)
                    atWordStart = false
                }
            }
            start = end
            end = iterator.next()
        }
        val keys = mutableListOf(T9Key(original.toString(), originalRanges))
        if (converter != null) {
            keys.add(T9Key(full.toString(), fullRanges))
            keys.add(T9Key(initials.toString(), initialRanges))
        }
        return keys.filter { it.digits.isNotEmpty() }.distinctBy { it.digits to it.ranges }
    }

    private suspend fun buildT9Index(
        contacts: List<Contact>, layout: CyrillicLayout?, language: String
    ): List<T9Entry> {
        val converter = createTransliterationConverter(language)
        val result = ArrayList<T9Entry>(contacts.size)
        for (contact in contacts) {
            currentCoroutineContext().ensureActive()
            val name = contact.getNameToDisplay()

            val pinyin = converter?.takeIf { language == "zh" && hanRegex?.containsMatchIn(name) == true }
            val keys = buildNameKeys(name, layout, pinyin)
            val allKeys = if (language == "ja" && converter != null && kanaRegex?.containsMatchIn(name) == true) {
                (keys + buildJapaneseKey(name, layout, converter))
                    .filter { it.digits.isNotEmpty() }
                    .distinctBy { it.digits to it.ranges }
            } else keys
            result.add(T9Entry(contact, name, allKeys))
        }
        return result
    }

    private suspend fun filterContactsT9(
        text: String, contacts: List<Contact>, index: List<T9Entry>
    ): T9Result {
        if (text.isEmpty()) return T9Result(contacts)
        val phoneMatches = ArrayList<Contact>()
        val nameMatches = ArrayList<Contact>()
        val highlights = HashMap<Pair<String, Int>, ContactsAdapter.NameHighlight>()
        val canMatchName = text.all { it in '0'..'9' }
        for (entry in index) {
            currentCoroutineContext().ensureActive()
            val contact = entry.contact
            val ranges = if (canMatchName) entry.keys.firstNotNullOfOrNull { key ->
                key.match(text).takeIf { it.isNotEmpty() }
            }.orEmpty() else emptyList()
            if (ranges.isNotEmpty()) {
                highlights[contact.source to contact.rawId] =
                    ContactsAdapter.NameHighlight(entry.name, ranges)
            }
            if (contact.doesContainPhoneNumber(text)) phoneMatches.add(contact)
            else if (ranges.isNotEmpty()) nameMatches.add(contact)
        }
        return T9Result(phoneMatches + nameMatches, highlights)
    }

    /** Numerické filtrování – pouze shoda číslic bez T9. */
    private suspend fun filterContactsNumeric(text: String, contacts: List<Contact>): List<Contact> {
        val normalizedInput = text.filter { it.isDigit() }
        return contacts.filter { contact ->
            currentCoroutineContext().ensureActive()
            contact.phoneNumbers.any { phone ->
                phone.normalizedNumber.filter { it.isDigit() }.contains(normalizedInput)
            }
        }
    }

    private fun handleSecretCode(secretCode: String) {
        if (isOreoPlus()) {
            if (isDefaultDialer()) {
                telephonyManager?.sendDialerSpecialCode(secretCode)
            } else {
                launchSetDefaultDialerIntent()
            }
        } else {
            sendBroadcast(
                Intent("android.provider.Telephony.SECRET_CODE").apply {
                    data = "android_secret_code://$secretCode".toUri()
                }
            )
        }
    }

    private fun dialpadPressed(char: Char, view: View?) {
        binding.dialpadInput.addCharacter(char)
        maybePerformDialpadHapticFeedback(view)
    }

    private fun clearChar(view: View) {
        binding.dialpadInput.dispatchKeyEvent(getKeyEvent(KeyEvent.KEYCODE_DEL))
        maybePerformDialpadHapticFeedback(view)
    }

    private fun clearInput() {
        binding.dialpadInput.setText("")
    }

    private fun clearInputWithDelay() {
        lifecycleScope.launch {
            delay(1000)
            clearInput()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        if (requestCode == REQUEST_CODE_SET_DEFAULT_DIALER && isDefaultDialer()) {
            dialpadValueChanged(binding.dialpadInput.value)
        }
    }

    @Suppress("DEPRECATION") // Vibrator API 31+ = VibratorManager; ponecháno pro jednoduchost
    private fun zavibruj() {
        val v = vibrator
        if (v?.hasVibrator() == true) {
            v.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun initCall(number: String = binding.dialpadInput.value, name: String? = null) {
        if (!bLongClick) zavibruj()

        val sNumberForCall = config.lastOutgoingCallNumber

        if (number.isEmpty() && sNumberForCall.isEmpty()) return

        if (number.isEmpty() && sNumberForCall.isNotEmpty()) {
            bLastOutgoingNumber = true
            binding.dialpadInput.setText(sNumberForCall)
            binding.dialpadInput.setSelection(sNumberForCall.length)
            return
        }

        when (number) {
            "*", "#" -> {
                bLastOutgoingNumber = true
                mtsGlobalAll.mtsSwhoDetailDialer(this, sNumberForCall, bLongClick, config.lastOutgoingCallNumberSim, onDismiss = { finishDialpadActivity() })
                clearInputWithDelay()
            }
            "*#06#" -> {
                CallHelper.showIMEIDialog(this)
                clearInputWithDelay()
                return
            }
            else -> {
                val iSimSlot = if (number == sNumberForCall) config.lastOutgoingCallNumberSim
                else 0
                mtsGlobalAll.mtsSwhoDetailDialer(this, number, bLongClick, iSimSlot, onDismiss = { finishDialpadActivity() })
                clearInputWithDelay()
            }
        }
    }

    private fun finishDialpadActivity() {
        if (DebugFlag.isDebugMode()) return
        if (config.noFinishDialPadActivity) return
        finish()
    }

    private fun initCallWithSimSelector(): Boolean {
        zavibruj()
        val number = binding.dialpadInput.value
        if (number.isEmpty()) return false
        bLongClick = true
        return false
    }

    private fun speedDial(id: Int): Boolean {
        if (binding.dialpadInput.value.length == 1) {
            val speedDial = speedDialValues.firstOrNull { it.id == id }
            if (speedDial?.isValid() == true) {
                initCall(speedDial.number, speedDial.getName(this))
                return true
            }
        }
        return false
    }

    // ── Tóny a haptika ───────────────────────────────────────────────────────

    private fun startDialpadTone(char: Char) {
        if (config.dialpadBeeps) {
            pressedKeys.add(char)
            toneGeneratorHelper?.startTone(char)
        }
    }

    private fun stopDialpadTone(char: Char) {
        if (config.dialpadBeeps) {
            if (!pressedKeys.remove(char)) return
            if (pressedKeys.isEmpty()) {
                toneGeneratorHelper?.stopTone()
            } else {
                startDialpadTone(pressedKeys.last())
            }
        }
    }

    private fun maybePerformDialpadHapticFeedback(view: View?) {
        if (config.dialpadVibration) {
            view?.performHapticFeedback()
        }
    }

    private fun performLongClick(view: View, char: Char) {
        if (char == '0') {
            clearChar(view)
            dialpadPressed('+', view)
        } else {
            val handled = speedDial(char.digitToInt())
            if (handled) {
                stopDialpadTone(char)
                clearChar(view)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupCharClick(view: View, char: Char, longClickable: Boolean = true) {
        view.isClickable = true
        view.isLongClickable = true
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dialpadPressed(char, view)
                    startDialpadTone(char)
                    if (longClickable) {
                        longPressHandler.removeCallbacksAndMessages(null)
                        longPressHandler.postDelayed(
                            { performLongClick(view, char) },
                            longPressTimeout
                        )
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    stopDialpadTone(char)
                    if (longClickable) longPressHandler.removeCallbacksAndMessages(null)
                }
                MotionEvent.ACTION_MOVE -> {
                    val inBounds = if (event.rawX.isNaN() || event.rawY.isNaN()) false
                    else view.boundingBox.contains(event.rawX.roundToInt(), event.rawY.roundToInt())

                    if (!inBounds) {
                        stopDialpadTone(char)
                        if (longClickable) longPressHandler.removeCallbacksAndMessages(null)
                    }
                }
            }
            false
        }
    }
}
