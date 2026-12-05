package cz.mts.phone.recorder

import android.content.Context

/**
 * Uložení Shizuku auth klíče (z bezdrátového ladění) do SharedPreferences.
 * Zavolej setAuthKey() odněkud ze svého Settings UI; getAuthKey() se pak
 * použije automaticky v CallRecordingManager při každém startu nahrávání.
 */
object ShizukuAuthKeyStore {
    private const val PREFS_NAME = "shizuku_recorder_prefs"
    private const val KEY_AUTH = "shizuku_auth_key"

    private const val KEY_USE_SCRCPY = "use_scrcpy"

    /** true = puvodni scrcpy, false = primy AudioRecord. Vychozi hodnota zachovava stary rezim. */
    const val DEFAULT_USE_SCRCPY = false

    fun getUseScrcpy(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_USE_SCRCPY, DEFAULT_USE_SCRCPY)

    fun setUseScrcpy(context: Context, useScrcpy: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_USE_SCRCPY, useScrcpy).apply()
    }

    fun getAuthKey(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_AUTH, "") ?: ""
    }

    fun setAuthKey(context: Context, key: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_AUTH, key).apply()
    }
}
