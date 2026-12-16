package cz.mts.callfilter

import android.content.Context
import android.content.SharedPreferences

/**
 * Nastavení, které zdroje se mají při ověřování čísla používat.
 * Zapisuje MainActivity (tlačítko OK), čte CallFilterProvider při každém lookup_number.
 */
object MTsCallfilterSettings {

    private const val PREFS = "callfilter_settings"
    private const val KEY_CALLFILTER = "use_callfilter_app"
    private const val KEY_MUZUTOZVEDNOUT = "use_muzutozvednout"
    private const val KEY_PHONEBLOCK = "use_phoneblock"
    private const val KEY_PHONEBLOCK_TOKEN = "phoneblock_token"
    private const val KEY_PRIVACY_CONSENT = "privacy_consent"

    data class Sources(
        val callfilter: Boolean,
        val muzutozvednout: Boolean,
        /** true jen když je zaškrtnuto A zároveň je vyplněný token */
        val phoneBlock: Boolean,
        val phoneBlockToken: String,
        /** Uživatel potvrdil, že četl zásady ochrany soukromí a souhlasí */
        val consent: Boolean = false
    )

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): Sources {
        val p = prefs(ctx)
        val token = p.getString(KEY_PHONEBLOCK_TOKEN, "").orEmpty().trim()
        return Sources(
            // Výchozí hodnoty = původní chování (Callfilter.app a muzutozvednout zapnuté, PhoneBlock bez tokenu vypnutý)
            callfilter = p.getBoolean(KEY_CALLFILTER, false),
            muzutozvednout = p.getBoolean(KEY_MUZUTOZVEDNOUT, false),
            phoneBlock = p.getBoolean(KEY_PHONEBLOCK, false),
            phoneBlockToken = token,
            consent = p.getBoolean(KEY_PRIVACY_CONSENT, false)
        )
    }

    fun save(
        ctx: Context,
        callfilter: Boolean,
        muzutozvednout: Boolean,
        phoneBlock: Boolean,
        phoneBlockToken: String,
        consent: Boolean
    ) {
        prefs(ctx).edit()
            .putBoolean(KEY_CALLFILTER, callfilter)
            .putBoolean(KEY_MUZUTOZVEDNOUT, muzutozvednout)
            .putBoolean(KEY_PHONEBLOCK, phoneBlock)
            .putString(KEY_PHONEBLOCK_TOKEN, phoneBlockToken.trim())
            .putBoolean(KEY_PRIVACY_CONSENT, consent)
            .apply()
    }
}