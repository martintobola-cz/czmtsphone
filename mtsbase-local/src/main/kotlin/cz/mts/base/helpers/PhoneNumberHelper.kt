package cz.mts.base.helpers

import android.content.Context
import android.util.LruCache
import io.michaelrocks.libphonenumber.android.NumberParseException
import io.michaelrocks.libphonenumber.android.PhoneNumberUtil
import io.michaelrocks.libphonenumber.android.Phonenumber
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object PhoneNumberHelper {

    @Volatile
    private var util: PhoneNumberUtil? = null

    fun init(context: Context) {
        if (util != null) return
        synchronized(this) {
            if (util == null) {
                util = PhoneNumberUtil.createInstance(context.applicationContext)
            }
        }
    }

    private val phoneUtil: PhoneNumberUtil
        get() = util ?: throw IllegalStateException("PhoneNumberHelper.init(context) nebylo zavoláno")

    //private val geocoder: PhoneNumberOfflineGeocoder = PhoneNumberOfflineGeocoder.getInstance()

    // Jazyk telefonu je jen POSLEDNÍ záchrana pro region (nemusí odpovídat zemi SIM, může být i prázdný).
    //private val defaultRegion: String get() = Locale.getDefault().country

    //parsování čísel pro vlajky ke státům
    private val parseCache = LruCache<String, Phonenumber.PhoneNumber>(200)
    const val RECENTS_CACHE_SIZE = 1000

    private data class RecentsKey(val number: String, val region: String)

    // null = ještě nespočítáno, "" v country = číslo je neplatné / zemi nelze určit
    private data class RecentsEntry(
        val country: String? = null,
        val formatted: String? = null
    )

    // společná cache pro getFlagForRecents a numberForRecents
    private val recentsCache = LruCache<RecentsKey, RecentsEntry>(RECENTS_CACHE_SIZE)

    private const val GLOBE = "🌐"

    private class HomeInfo(
        val plusPrefix: String,
        val unique: Boolean,
        val exitPrefix: String
    )

    private val homeInfoCache = ConcurrentHashMap<String, HomeInfo>()

    // Mezinárodní výstupní prefix (libphonenumber pro něj nemá veřejné API). Default "00".
    private val exitPrefixes = mapOf(
        "US" to "011", "CA" to "011",
        "JP" to "010",
        "AU" to "0011",
        "RU" to "810", "KZ" to "810"
    )

    private fun homeInfo(region: String): HomeInfo? {
        homeInfoCache[region]?.let { return it }
        val cc = phoneUtil.getCountryCodeForRegion(region)
        if (cc <= 0) return null
        val info = HomeInfo(
            plusPrefix = "+$cc",
            unique = phoneUtil.getRegionCodesForCountryCode(cc).size == 1,
            exitPrefix = exitPrefixes[region] ?: "00"
        )
        homeInfoCache[region] = info
        return info
    }

    /**
     * Vrátí číslo ve tvaru "+<kód><číslo>", POUZE pokud jde potenciálně o zahraniční číslo.
     * null = lokální (národní formát nebo domácí předvolba), servisní kód, příliš krátké nebo nepoužitelné.
     * Nepoužívá libphonenumber parser, takže je levné.
     */
    private fun toInternationalOrNull(number: String?, simRegion: String): String? {
        if (number.isNullOrBlank()) return null
        val raw = number.trim()
        if (raw.any { it == '*' || it == '#' }) return null

        val home = homeInfo(simRegion) ?: return null
        val cleaned = normalizeDigitsOnly(raw, true)          // zachová + jen na začátku

        val intl = when {
            cleaned.startsWith("+") -> cleaned
            cleaned.startsWith(home.exitPrefix) -> "+" + cleaned.substring(home.exitPrefix.length)
            else -> return null  // národní formát = lokální
        }
        if (intl.length <= 4) return null //příliš krátké číslo
        if (home.unique && intl.startsWith(home.plusPrefix)) return null // domácí předvolba
        return intl
    }

    private fun parseNumber(number: String?, region: String? = null): Phonenumber.PhoneNumber? {
        if (number.isNullOrBlank()) return null
        val normalized = normalizeDigitsOnly(number, true)
        if (normalized.isBlank() || normalized.length <= 4) return null
        val key = "$normalized|$region"
        parseCache.get(key)?.let { return it }
        val parsed = try {
            phoneUtil.parse(normalized, region)
        } catch (_: NumberParseException) {
            null
        }
        if (parsed != null) parseCache.put(key, parsed)
        return parsed
    }


    //používá se pro zobrazení vlajky v aktivitách kde není nutná rychlost
    //dříve vracelo vlajku i description, nyní jen vlajku, protože MichaelRocks nemá implementaci ...
    //region musí být UPERCASE string !!!
    fun getCountryAndDescriptionWithFlag(number: String?, region: String? = null, locale: Locale, noDestription: Boolean = false): String {
        val parsed = parseNumber(number, region) ?: return ""
        val numberRegion = phoneUtil.getRegionCodeForNumber(parsed) ?: return ""
        if (numberRegion == "001") return GLOBE
        val name = getCountryName(numberRegion, locale).ifEmpty { numberRegion }
        return if (name.isBlank() || noDestription) "${regionToFlag(numberRegion)} $numberRegion"
               else "${regionToFlag(numberRegion)} $numberRegion - $name"
    }


    fun getCountryName(region: String, locale: Locale): String {
        // setRegion() by na neplatném vstupu vyhodil IllformedLocaleException
        if (region.length != 2 || !region.all { it.uppercaseChar() in 'A'..'Z' }) return ""
        val name = Locale.Builder().setRegion(region).build().getDisplayCountry(locale)
        // u neznámého kódu se vrací samotný kód
        return if (name.equals(region, ignoreCase = true)) "" else name
    }

    //sestavení emoji vlajky dané země
    private fun regionToFlag(code: String): String {
        if (code.length != 2 || !code.all { it.uppercaseChar() in 'A'..'Z' }) return ""
        val c1 = Character.toChars(code[0].uppercaseChar() - 'A' + 0x1F1E6)
        val c2 = Character.toChars(code[1].uppercaseChar() - 'A' + 0x1F1E6)
        return String(c1) + String(c2)
    }

     // Vlajka země pro čísla z CallLogu, rychlost je klíčová !
     // number     = číslo tak, jak je v CallLogu (klíč cache)
     // region     = země, ve které se číslo vykládá (Calls.COUNTRY_ISO)
     // normalized = Calls.CACHED_NORMALIZED_NUMBER, pokud existuje
     // homeRegion = země SIM, vůči ní se posuzuje, zda je číslo zahraniční
     // OUT: "" u domácích čísel, servisní kódy, neplatná a nerozpoznatelná čísla.
     //      🌐 pro negeografická čísla (+800, +882...),
     //         jinak emoji vlajky země
    fun getFlagForRecents(
        number: String?,
        region: String,
        normalized: String = "",
        homeRegion: String = region
    ): String {
        val source = normalized.ifBlank { number.orEmpty() }
        // levný textový filtr, drtivá většina (domácích) čísel skončí tady
        val candidate = flagCandidate(source, region, homeRegion) ?: return ""
        val entry = resolveRecents(RecentsKey(number.orEmpty(), region), candidate, needFormat = false)
        return flagFor(entry.country, homeRegion)
    }

    // Naplnění cache dopředu (volat z vlákna na pozadí), parsuje se nejvýše jednou
    fun precacheForRecents(
        number: String,
        region: String,
        normalized: String,
        homeRegion: String,
        needFormat: Boolean
    ) {
        val candidate = flagCandidate(normalized.ifBlank { number }, region, homeRegion)
        if (candidate == null && !needFormat) return
        resolveRecents(RecentsKey(number, region), candidate, needFormat)
    }

    // null = vlajka se určitě nezobrazí a není potřeba parsovat
    private fun flagCandidate(source: String, region: String, homeRegion: String): String? {
        if (region == homeRegion) return toInternationalOrNull(source, homeRegion)

        // roaming: i číslo v národním formátu navštívené země je pro nás zahraniční
        val raw = source.trim()
        if (raw.any { it == '*' || it == '#' }) return null
        val digits = normalizeDigitsOnly(raw)
        if (digits.length <= 4) return null
        return toInternationalOrNull(digits, region) ?: digits
    }

    private fun flagFor(country: String?, homeRegion: String): String = when {
        country.isNullOrEmpty() -> ""
        country.equals(homeRegion, ignoreCase = true) -> ""
        country == "001" -> GLOBE
        else -> regionToFlag(country)
    }

    // u předvolby s jediným regionem vrací getRegionCodeForNumber region i pro nesmyslné číslo, proto isValidNumber
    private fun parseValidOrNull(input: String, region: String): Phonenumber.PhoneNumber? =
        try {
            phoneUtil.parse(input, region).takeIf { phoneUtil.isValidNumber(it) }
        } catch (_: NumberParseException) {
            null
        }

    // Dopočítá jen to, co je potřeba a v cache ještě chybí
    private fun resolveRecents(key: RecentsKey, candidate: String?, needFormat: Boolean): RecentsEntry {
        var entry = recentsCache.get(key) ?: RecentsEntry()
        val needCountry = candidate != null && entry.country == null
        val needFormatted = needFormat && entry.formatted == null
        if (!needCountry && !needFormatted) return entry

        var parsedCandidate: Phonenumber.PhoneNumber? = null
        if (needCountry && candidate != null) {
            parsedCandidate = parseValidOrNull(candidate, key.region)
            val country = parsedCandidate?.let { phoneUtil.getRegionCodeForNumber(it) }.orEmpty()
            entry = entry.copy(country = country)
        }

        if (needFormatted) {
            // pokud vlajka parsovala totéž číslo, výsledek se použije znovu
            val sameNumber = needCountry &&
                (candidate == normalizeDigitsOnly(key.number.trim()) ||
                    candidate == toInternationalOrNull(key.number, key.region))
            entry = entry.copy(
                formatted = formatWithLibPhoneNumber(key.number, key.region, sameNumber, parsedCandidate)
            )
        }

        recentsCache.put(key, entry)
        return entry
    }

    // Normalizace – pouze čísla a + na začátku pokud bylo
    fun normalizeDigitsOnly(number: String?, bNechejPlus: Boolean = true): String {
        if (number.isNullOrBlank()) return ""
        if (bNechejPlus) {
            if (number.any { it == '*' || it == '#' }) return number //pause/wait znaky
        }
        val sb = StringBuilder()
        var startsWithPlus = false
        for ((i, c) in number.withIndex()) {
            if (i == 0 && c == '+') { startsWithPlus = true; continue }
            if (c.isDigit()) sb.append(c)
        }
        return if (startsWithPlus && bNechejPlus) "+$sb" else sb.toString()
    }


    fun numberForRecents(
        sInput: String,
        format: Boolean = true,
        region: String
    ): String =
        if (!format) sInput
        else resolveRecents(RecentsKey(sInput, region), candidate = null, needFormat = true)
            .formatted ?: sInput


    /**
     * Dvoupísmenný ISO kód země VELKÝMI písmeny, jinak null.
     * libphonenumber vyžaduje velká písmena a zná jen své regiony, kdežto TelephonyManager
     * (simCountryIso / networkCountryIso) vrací malá ("cz").
     */
    fun normalizeRegionOrNull(iso: String?): String? =
        iso?.trim()
            ?.takeIf { it.length == 2 }
            ?.uppercase(Locale.ROOT)
            ?.takeIf { it in phoneUtil.supportedRegions }


    /**
     * E.164 (+číslice) POUZE pokud je číslo platné pro daný region (číslo s +, resp. s mezinárodní
     * předvolbou země, nepotřebuje region vůbec). Jinak null = "nejde převést", nic se nedomýšlí:
     * krátká / servisní / neplatná čísla (i neplatné číslo začínající +) vrací null.
     *
     * Na rozdíl od normalizeNumberE164() tedy nikdy nevrací "číslice jako fallback".
     */
    //použito jen pro blokování a také pro nahlášení spamu z recentcalls (bez cache, nejde o hot path)
    fun toE164OrNull(number: String?, region: String? = null, defaultRegion: String): String? {
        val raw = number?.trim()
        if (raw.isNullOrEmpty()) return null
        // * a # jsou servisní kódy, ne telefonní číslo (normalizeDigitsOnly by je vrátilo beze změny)
        if (raw.any { it == '*' || it == '#' }) return null

        val normalized = normalizeDigitsOnly(raw)
        if (normalized.length < 4) return null

        val reg = normalizeRegionOrNull(region) ?: defaultRegion

        return try {
            val parsed = phoneUtil.parse(normalized, reg)
            if (phoneUtil.isValidNumber(parsed)) {
                phoneUtil.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
            } else {
                null
            }
        } catch (_: NumberParseException) {
            null
        }
    }

    //použito pouze pro funkcionalitu blokování čísel !!!
    //do blokovaní dávat čísla s mezinárodní předvolbou!,
    //v opačném případě nelze garantovat přidání správné mezinárodní předvolby - výchozí je totiž appLocaleCountry() což je jazyk aplikace !!!
    fun normalizeNumberE164(
        numberIN: String?,
        isoCountry: String,
        format: Boolean = true
    ): String {
        val number = normalizeDigitsOnly(numberIN)
        if (number.isBlank()) return ""
        if (number.length < 4) return number

        return try {
            val parsed = phoneUtil.parse(number, isoCountry)
            if (!phoneUtil.isValidNumber(parsed)) {
                number
            } else if (!format) {
                phoneUtil.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
            } else {
                phoneUtil.format(parsed, PhoneNumberUtil.PhoneNumberFormat.INTERNATIONAL)
            }
        } catch (_: NumberParseException) {
            number
        }
    }


    /** Rychlá shoda čísel (EXACT/NSN) */
    //nevýhoda tohoto řešení je že číslo bez předvolby (např. 123456) vyjde pozitivně s libovolnou nmezinárodní předvolbou (+420123456, +421123456...) !!!
    //bylo by lepší před porovnáním doplnit i region pro čísla bez + na začátku -> phoneUtil.parse("123 456", "CZ")
    fun areSamePhoneNumber(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        return try {
            when (phoneUtil.isNumberMatch(a, b)) {
                PhoneNumberUtil.MatchType.EXACT_MATCH,
                PhoneNumberUtil.MatchType.NSN_MATCH -> true
                else -> false
            }
        } catch (_: Exception) { false }
    }


    fun isPhoneNumber(sString: String, isoCountry: String? = null): Boolean {
        if (sString.isBlank() || sString.length < 4) return false
        return try {
            val parsed = phoneUtil.parse(sString, isoCountry)
            phoneUtil.isValidNumber(parsed)
        } catch (_: NumberParseException) {
            false
        }
    }


    // neúspěch vrací vstup, ten se také uloží do cache, ať se výjimka neopakuje
    private fun formatWithLibPhoneNumber(
        raw: String,
        region: String,
        isParsed: Boolean,
        alreadyParsed: Phonenumber.PhoneNumber?
    ): String {
        val input = raw.trim()
        if (input.isEmpty()) return ""
        if (input.any { it == '*' || it == '#' }) return input

        // null = neplatné podle číslovacího plánu
        val number = (if (isParsed) alreadyParsed else parseValidOrNull(input, region)) ?: return input

        // mezinárodní předvolba se liší podle země (00, 011, 010, 0011, 810)
        val digits = normalizeDigitsOnly(input)
        val exitPrefix = homeInfo(region)?.exitPrefix ?: "00"
        val isInternationalInput = digits.startsWith("+") || digits.startsWith(exitPrefix)

        val format = if (isInternationalInput) PhoneNumberUtil.PhoneNumberFormat.INTERNATIONAL
        else PhoneNumberUtil.PhoneNumberFormat.NATIONAL
        return phoneUtil.format(number, format)
    }

}
