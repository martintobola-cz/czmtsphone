package cz.mts.callfilter

import android.app.Activity
import java.util.Locale
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher


private const val PRIVACY_URL = "https://github.com/martintobola-cz/czmtsphone/blob/main/PRIVACY-callfilter.md"

// ---- Barvy (snadná úprava na jednom místě) ----
private val COLOR_PRIMARY = 0xFFF57C00.toInt()          // hlavní barva
private val COLOR_BACKGROUND_DAY = 0xFFFFFFFF.toInt()   // pozadí – denní režim
private val COLOR_BACKGROUND_NIGHT = 0xFF000000.toInt() // pozadí – noční režim
private val COLOR_TEXT_DAY = 0xFF000000.toInt()         // text – denní režim
private val COLOR_TEXT_NIGHT = 0xFFFFFFFF.toInt()       // text – noční režim
private val COLOR_LINK = COLOR_PRIMARY                  // klikací odkazy (oba režimy)
private val COLOR_BUTTON_BACKGROUND = COLOR_PRIMARY     // pozadí tlačítek (oba režimy)
private val COLOR_BUTTON_TEXT = 0xFFFFFFFF.toInt()      // text na tlačítkách (vždy)
private val COLOR_CHECKBOX = COLOR_PRIMARY              // zaškrtávátko
private val COLOR_CONSENT_TEXT = COLOR_PRIMARY          // text souhlasu nad tlačítkem
private val COLOR_BOTTOM_BACKGROUND = 0xFF212121.toInt() // spodní sekce + systémová navigace (oba režimy)

class MTsCallfilterMainActivity : Activity() {

    // Nenull, dokud je místo informačního textu zobrazen výsledek testu
    private var infoRestorer: (() -> Unit)? = null
    // OnBackInvokedCallback (API 33+), registrovaný jen když je zobrazen výsledek testu
    private var backCallback: Any? = null

    /** Zavolat při zobrazení výsledku testu: tlačítko Zpět pak vrátí informační text. */
    private fun onResultShown(restore: () -> Unit) {
        infoRestorer = restore
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && backCallback == null) {
            val cb = OnBackInvokedCallback { restoreInfoText() }
            backCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb
            )
        }
    }

    private fun restoreInfoText() {
        val restore = infoRestorer ?: return
        infoRestorer = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (backCallback as? OnBackInvokedCallback)?.let {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
            }
            backCallback = null
        }
        restore()
    }

    // Pro Android < 13 (a jako pojistka); na 13+ se používá OnBackInvokedCallback
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        if (infoRestorer != null) restoreInfoText() else super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // ---- UI vytvořené v kódu (bez activity_main.xml) ----

        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        // Detekce nočního režimu
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val colorBackground = if (isNight) COLOR_BACKGROUND_NIGHT else COLOR_BACKGROUND_DAY
        val colorText = if (isNight) COLOR_TEXT_NIGHT else COLOR_TEXT_DAY
        val colorHint = (colorText and 0x00FFFFFF) or 0x80000000.toInt() // text s 50% průhledností

        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

        fun status() = TextView(this).apply {
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(colorText)
            setLinkTextColor(COLOR_LINK)
        }

        fun checkBox() = CheckBox(this).apply {
            buttonTintList = ColorStateList.valueOf(COLOR_CHECKBOX)
        }

        fun row(tvStatus: TextView, cb: CheckBox?) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tvStatus, LinearLayout.LayoutParams(0, WRAP, 1f))
            if (cb != null) addView(cb, LinearLayout.LayoutParams(WRAP, WRAP))
        }

        val etInput = EditText(this).apply {
            setTextColor(colorText)
            setHintTextColor(colorHint)
        }
        val btnVerify = Button(this).apply {
            setTextColor(COLOR_BUTTON_TEXT)
            setBackgroundColor(COLOR_BUTTON_BACKGROUND)
            // Výchozí výška tlačítka je 48dp, zde 3/4 = 36dp
            minHeight = dp(32)
            minimumHeight = dp(32)
        }

        val tvPhoneStatus = status()
        val tvCallfilterStatus = status()
        val tvMuzutozvednoutStatus = status()
        val tvPhoneBlockStatus = status()
        val cbCallfilter = checkBox()
        val cbMuzutozvednout = checkBox()
        val cbPhoneBlock = checkBox()

        val tvPhoneBlockInfo = TextView(this).apply {
            setTextColor(colorText)
        }
        val etPhoneBlockToken = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setTextColor(colorText)
            setHintTextColor(colorHint)
        }
        val phoneBlockTokenContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(tvPhoneBlockInfo, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(etPhoneBlockToken, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        val tv = TextView(this).apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setLineSpacing(0f, 1.4f)
            setTextColor(colorText)
            setLinkTextColor(COLOR_LINK)
        }

        val cbConsent = checkBox().apply {
            minHeight = dp(48)
            setPaddingRelative(paddingStart, paddingTop, dp(16), paddingBottom)
            setTextColor(COLOR_CONSENT_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }

        val btn = Button(this).apply {
            setTextColor(COLOR_BUTTON_TEXT)
            setBackgroundColor(COLOR_BUTTON_BACKGROUND)
            setTypeface(typeface, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        // Horní řádek: EditText + tlačítko Test
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(etInput, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(btnVerify, LinearLayout.LayoutParams(WRAP, WRAP).apply {
                marginStart = dp(8)
            })
        }

        // Zdroje: stav aplikací a online API
        val sources = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(16), 0, dp(16), 0)
            addView(row(tvPhoneStatus, null))
            addView(row(tvCallfilterStatus, cbCallfilter))
            addView(row(tvMuzutozvednoutStatus, cbMuzutozvednout))
            addView(row(tvPhoneBlockStatus, cbPhoneBlock))
            addView(phoneBlockTokenContainer)
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(topRow, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(sources, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(tv, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        val scroll = ScrollView(this).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = true
            addView(content, ViewGroup.LayoutParams(MATCH, WRAP))
        }

        // Spodní sekce: souhlas + tlačítko uložit (tmavé pozadí, sahá i pod navigační lištu)
        val bottomSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BOTTOM_BACKGROUND)
            addView(cbConsent, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                marginStart = dp(16)
            })
            addView(btn, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                topMargin = dp(9)
            })
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorBackground)
            addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(bottomSection, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        // Systémové lišty a klávesnice: nahoře a po stranách odsazení obsahu,
        // dole odsazení uvnitř spodní sekce (její pozadí tak zasahuje pod navigační lištu)
        root.setOnApplyWindowInsetsListener { _, insets ->
            val left: Int
            val top: Int
            val right: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                val ime = insets.getInsets(WindowInsets.Type.ime())
                left = bars.left
                top = bars.top
                right = bars.right
                bottom = maxOf(bars.bottom, ime.bottom)
            } else {
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            scroll.setPadding(left, top, right, 0)
            bottomSection.setPadding(left, 0, right, bottom)
            insets
        }

        setContentView(root)

        // Navigační lišta ve stejné barvě jako spodní sekce (od Androidu 15 se použije průhledná
        // lišta a o barvu se stará pozadí spodní sekce)
        @Suppress("DEPRECATION")
        window.navigationBarColor = COLOR_BOTTOM_BACKGROUND

        btn.text = "OK"
        btnVerify.setText("Test")

        val locale = Locale.getDefault()
        var bCzech = false

        when (locale.language) {
            "cs" -> {bCzech = true }
            "sk" -> {bCzech = true }
        }

        // ---- Stav aplikací a zdrojů (řádky v layoutu) ----

        etInput.hint = if (bCzech) "Zadej hodnotu" else "Enter a number"

        if (bCzech) {
            btn.text = "Uložit nastavení"
            etInput.setText("+421312304119")
        }
        else {
            btn.text = "Save settings"
            etInput.setText("+18775569255")
        }

        val sEmojiFilter = if (isAppInstalled("callfilter.app"))  "📦✅  (callfilter.app)"
        else  "📦❌  (callfilter.app)  ⬇️"

        val sEmojiPhone = if (isAppInstalled("cz.mts.phone"))  "📦✅  (cz.mts.phone)"
        else  "📦❌  (cz.mts.phone)  ⬇️"

        setLinkedText(tvPhoneStatus, sEmojiPhone, "cz.mts.phone") { openPlayStore("cz.mts.phone") }
        setLinkedText(tvCallfilterStatus, sEmojiFilter, "callfilter.app") { openPlayStore("callfilter.app") }
        setLinkedText(tvMuzutozvednoutStatus, "🌐✅  shouldianswer.com", "shouldianswer.com") {
            openUrl("https://www.shouldianswer.com/")
        }
        setLinkedText(tvPhoneBlockStatus, "🌐✅  phoneblock.net", "phoneblock.net") {
            openUrl("https://phoneblock.net/phoneblock/")
        }

        cbCallfilter.contentDescription = "callfilter.app"
        cbMuzutozvednout.contentDescription = "shouldianswer.com"
        cbPhoneBlock.contentDescription = "phoneblock.net"

        // ---- Uložené nastavení ----

        val settings = MTsCallfilterSettings.load(this)
        cbCallfilter.isChecked = settings.callfilter
        cbMuzutozvednout.isChecked = settings.muzutozvednout
        cbPhoneBlock.isChecked = settings.phoneBlock

        etPhoneBlockToken.hint = "your phoneblock.net token"
        etPhoneBlockToken.setText(settings.phoneBlockToken)
        tvPhoneBlockInfo.text = ""
        tvPhoneBlockInfo.visibility = View.GONE

        // Souhlas se zásadami: OK je aktivní jen při zaškrtnutí
        cbConsent.text = if (bCzech) "Vše jsem si přečetl(a), rozumím tomu a souhlasím"
        else "I have read everything, understand it, and agree."
        cbConsent.isChecked = settings.consent

        // Pole pro token je vidět jen při zaškrtnutém PhoneBlock
        phoneBlockTokenContainer.visibility = if (cbPhoneBlock.isChecked) View.VISIBLE else View.GONE
        cbPhoneBlock.setOnCheckedChangeListener { _, checked ->
            phoneBlockTokenContainer.visibility = if (checked) View.VISIBLE else View.GONE
        }

        // ---- Popis aplikace ----

        val fullText = if (bCzech) listOf(
            "✅ vlevo u služby znamená, že je z Vašeho telefonu dostupná a můžete ji zvolit.",
            "🧩 Tato aplikace (cz.mts.callfilter) je doplňkem aplikace MTS Dialer (cz.mts.phone). Ten by měl být nainstalován, jinak je Vám tento callfilter k ničemu...",
            "📱 Můj MTS dialer se dotazuje této aplikace POUZE při příchozím hovoru, a to jen tehdy, když číslo volajícího NENÍ uloženo v kontaktech.",
            "🫴 Číslo volajícího se předá POUZE těm službám třetích stran, které si zde sami zaškrtnete. Tyto služby kontrolují číslo oproti svým vlastním databázím (ověřují reputaci čísla). Moje aplikace nemá účty, nesbírá analytická data a čísla neukládá. Jak dlouho služby třetích stran údaje uchovávají a jak s nimi nakládají, neovlivním – řídí se jejich vlastními zásadami. ",
            "📢 Tato aplikace také umožňuje nahlásit číslo jako obtěžující. V takovém případě se odešle službě Callfilter.app dané číslo a Váš komentář k němu.",
            "Podrobné info o fungování naleznete na mých www stránkách.",
            "📄 Zásady ochrany soukromí\n\n "
        ).joinToString("\n\n")
        else listOf(
            "✅ A checkmark next to a service means that it is available and can be selected.",
            "🧩 This app (cz.mts.callfilter) is an add-on for the MTS Dialer app (cz.mts.phone). The latter should be installed; otherwise, this app is of no use to you.",
            "📱 My app cz.mts.phone queries this app ONLY when receiving an incoming call, and only if the caller's number is NOT saved in your contacts.",
            "🫴 The caller's number is shared ONLY with the third-party services you explicitly select here. These services check the number against their own databases to verify its reputation. My app does not require accounts, collect analytics data, or store phone numbers. I have no control over how long third-party services retain your data or how they process it – this is governed by their own privacy policies. ",
            "📢 You can also report a number as unwanted. In this case, the number and your comment about it will be sent to Callfilter.app.",
            "For detailed information about how everything works, please visit my www.",
            "📄 Privacy Policy\n\n "
        ).joinToString("\n\n")

        val spannable = SpannableString(fullText)

        linkSpan(spannable, "cz.mts.callfilter") { openPlayStore("cz.mts.callfilter") }
        linkSpan(spannable, "cz.mts.phone") { openPlayStore("cz.mts.phone") }
        linkSpan(spannable, "www") { openUrl("https://github.com/martintobola-cz/czmtsphone/issues/11") }
        linkSpan(spannable, if (bCzech) "Zásady ochrany soukromí" else "Privacy Policy") { openUrl(PRIVACY_URL) }

        tv.text = spannable
        tv.movementMethod = LinkMovementMethod.getInstance()

        // Návrat informačního textu (po stisku Zpět při zobrazeném výsledku testu)
        val showInfoText = {
            tv.text = spannable
            scroll.scrollTo(0, 0)
        }

        // ---- Test (používá už ULOŽENÉ nastavení, viz CallFilterProvider) ----

        btnVerify.setOnClickListener {
            // Schovat klávesnici
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(etInput.windowToken, 0)
            etInput.clearFocus()

            // Test používá ULOŽENÉ nastavení – pokud se obrazovka liší, vyžádej uložení
            val saved = MTsCallfilterSettings.load(this)
            val differs = cbCallfilter.isChecked != saved.callfilter ||
                    cbMuzutozvednout.isChecked != saved.muzutozvednout ||
                    cbPhoneBlock.isChecked != saved.phoneBlock ||
                    (cbPhoneBlock.isChecked &&
                            etPhoneBlockToken.text.toString().trim() != saved.phoneBlockToken)
            if (differs) {
                Toast.makeText(
                    this,
                    if (bCzech) "Nejdříve uložte změny" else "Save changes before test",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }

            val number = etInput.text.toString()

            if (number.isBlank()) {
                return@setOnClickListener
            }

            tv.text = if (bCzech) ("Testuji...  " + number)
            else ("Testing...  " + number)
            onResultShown(showInfoText)
            Thread {
                val uri = Uri.parse("content://cz.mts.callfilter")
                val extras = Bundle().apply {
                    putString("phone_number", number)
                    putString("e164_phone_number", number.toE164OrEmpty())
                }
                val result = contentResolver.call(uri, "lookup_number", null, extras)

                runOnUiThread {
                    // Pokud uživatel mezitím stiskl Zpět (infoRestorer == null), výsledek nepřepisuj
                    if (result != null && infoRestorer != null) {
                        var sResult = result.toString().replaceFirst("Bundle[{", "")
                        sResult = sResult.replace(", ", "\n")
                        sResult = sResult.replace("}]", "")
                        tv.text = buildString {
                            listOf(
                                MTsCallfilterSavedResultsObject.sResultCallfilterApp,
                                MTsCallfilterSavedResultsObject.sResultShouldianswer,
                                MTsCallfilterSavedResultsObject.sResultPhoneBlock
                            ).filter { it.isNotBlank() }
                                .forEach {
                                    if (isNotEmpty()) append("\n\n")
                                    append(it)
                                }

                            if (sResult.isNotBlank()) {
                                if (isNotEmpty()) append("\n\n\n")
                                append("cz.mts.callfilter final output:\n")
                                append(sResult)
                            }
                        }
                    }
                    MTsCallfilterSavedResultsObject.sResultCallfilterApp = ""
                    MTsCallfilterSavedResultsObject.sResultPhoneBlock = ""
                    MTsCallfilterSavedResultsObject.sResultShouldianswer = ""
                }
            }.start()
        }

        // ---- OK: uloží výběr zdrojů (a token) a zavře aplikaci ----

        btn.setOnClickListener {
            if (!cbConsent.isChecked) {
                Toast.makeText(
                    this,
                    if (bCzech) "Zaškrtněte checkbox výše"
                    else "Please confirm checkbox above",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }

            val token = etPhoneBlockToken.text.toString().trim()

            // PhoneBlock bez tokenu nemůže fungovat – nenech uložit zaškrtnuté a prázdné
            if (cbPhoneBlock.isChecked && token.isEmpty()) {
                etPhoneBlockToken.error = if (bCzech) "Vlož token PhoneBlock" else "Enter the PhoneBlock token"
                etPhoneBlockToken.requestFocus()
                return@setOnClickListener
            }

            MTsCallfilterSettings.save(
                this,
                callfilter = cbCallfilter.isChecked,
                muzutozvednout = cbMuzutozvednout.isChecked,
                phoneBlock = cbPhoneBlock.isChecked,
                phoneBlockToken = token,
                consent = cbConsent.isChecked
            )
            finish()
        }
    }

    /** Nastaví text a udělá z výskytu [word] klikatelný odkaz. */
    private fun setLinkedText(view: TextView, text: String, word: String, action: () -> Unit) {
        val spannable = SpannableString(text)
        linkSpan(spannable, word, action)
        view.text = spannable
        view.movementMethod = LinkMovementMethod.getInstance()
    }

    /** Udělá z prvního výskytu [word] v [spannable] klikatelný odkaz. */
    private fun linkSpan(spannable: SpannableString, word: String, action: () -> Unit) {
        val start = spannable.toString().indexOf(word)
        if (start == -1) return
        spannable.setSpan(object : ClickableSpan() {
            override fun onClick(widget: View) {
                action()
            }
            override fun updateDrawState(ds: TextPaint) {
                super.updateDrawState(ds)
                ds.color = COLOR_LINK
                ds.isUnderlineText = true
            }
        }, start, start + word.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** Otevře libovolnou URL v prohlížeči. */
    private fun openUrl(url: String) {
        startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }

    fun isAppInstalled(packageName: String): Boolean {
        val pm = this.packageManager
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
    /** Otevře Google Play Store pro daný package. Pokud Play Store není nainstalován, otevře prohlížeč. */
    private fun openPlayStore(packageId: String) {
        val marketUri = Uri.parse("market://details?id=$packageId")
        val webUri    = Uri.parse("https://play.google.com/store/apps/details?id=$packageId")

        val intent = Intent(Intent.ACTION_VIEW, marketUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        if (intent.resolveActivity(packageManager) != null) {
            startActivity(intent)
        } else {
            startActivity(Intent(Intent.ACTION_VIEW, webUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    private val E164_REGEX = Regex("^\\+[1-9]\\d{1,14}$")

    /** Vrátí číslo v E.164, nebo prázdný řetězec, pokud neodpovídá. */
    fun String?.toE164OrEmpty(): String {
        if (this == null) return ""

        val trimmed = trim()
        val digits = trimmed.filter { it.isDigit() }
        val cleaned = if (trimmed.startsWith("+")) "+$digits" else digits

        return if (E164_REGEX.matches(cleaned)) cleaned else ""
    }

}