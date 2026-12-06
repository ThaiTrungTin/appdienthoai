package com.thaitrungtin.docthongbao.data

import android.content.Context
import android.content.SharedPreferences

class AppSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    var masterEnabled: Boolean
        get() = prefs.getBoolean(KEY_MASTER_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_MASTER_ENABLED, value).apply()

    var defaultUnlistedPriority: AppPriority
        get() = AppPriority.fromCode(
            prefs.getInt(KEY_DEFAULT_PRIORITY, AppPriority.NORMAL.code)
        )
        set(value) {
            val safe = if (value == AppPriority.MUTED) AppPriority.MUTED else AppPriority.NORMAL
            prefs.edit().putInt(KEY_DEFAULT_PRIORITY, safe.code).apply()
        }

    var importantReadMode: ImportantReadMode
        get() = ImportantReadMode.fromCode(
            prefs.getInt(KEY_IMPORTANT_MODE, ImportantReadMode.SENDER_MESSAGE.code)
        )
        set(value) = prefs.edit().putInt(KEY_IMPORTANT_MODE, value.code).apply()

    var delayAfterTingMs: Long
        get() = prefs.getLong(KEY_DELAY_MS, 1200L).coerceIn(0L, 3000L)
        set(value) = prefs.edit().putLong(KEY_DELAY_MS, value.coerceIn(0L, 3000L)).apply()

    var cooldownSeconds: Int
        get() = prefs.getInt(KEY_COOLDOWN_SEC, 8).coerceIn(0, 120)
        set(value) = prefs.edit().putInt(KEY_COOLDOWN_SEC, value.coerceIn(0, 120)).apply()

    var speechRate: Float
        get() = prefs.getFloat(KEY_SPEECH_RATE, 1.05f).coerceIn(0.7f, 1.6f)
        set(value) = prefs.edit().putFloat(KEY_SPEECH_RATE, value.coerceIn(0.7f, 1.6f)).apply()

    var speechPitch: Float
        get() = prefs.getFloat(KEY_SPEECH_PITCH, 1.0f).coerceIn(0.8f, 1.3f)
        set(value) = prefs.edit().putFloat(KEY_SPEECH_PITCH, value.coerceIn(0.8f, 1.3f)).apply()

    var audioChannelMode: AudioChannelMode
        get() = AudioChannelMode.fromCode(
            prefs.getInt(KEY_AUDIO_CHANNEL, AudioChannelMode.MEDIA.code)
        )
        set(value) = prefs.edit().putInt(KEY_AUDIO_CHANNEL, value.code).apply()

    var respectSilentVibrate: Boolean
        get() = prefs.getBoolean(KEY_RESPECT_SILENT, true)
        set(value) = prefs.edit().putBoolean(KEY_RESPECT_SILENT, value).apply()

    var respectDnd: Boolean
        get() = prefs.getBoolean(KEY_RESPECT_DND, true)
        set(value) = prefs.edit().putBoolean(KEY_RESPECT_DND, value).apply()

    var skipWhenScreenOn: Boolean
        get() = prefs.getBoolean(KEY_SKIP_SCREEN_ON, false)
        set(value) = prefs.edit().putBoolean(KEY_SKIP_SCREEN_ON, value).apply()

    var onlyWhenHeadphonesConnected: Boolean
        get() = prefs.getBoolean(KEY_ONLY_HEADPHONES, false)
        set(value) = prefs.edit().putBoolean(KEY_ONLY_HEADPHONES, value).apply()

    var quietHoursEnabled: Boolean
        get() = prefs.getBoolean(KEY_QUIET_HOURS_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_QUIET_HOURS_ENABLED, value).apply()

    var quietStartMinute: Int
        get() = prefs.getInt(KEY_QUIET_START_MIN, 22 * 60).coerceIn(0, 23 * 60 + 59)
        set(value) = prefs.edit().putInt(KEY_QUIET_START_MIN, value.coerceIn(0, 23 * 60 + 59)).apply()

    var quietEndMinute: Int
        get() = prefs.getInt(KEY_QUIET_END_MIN, 7 * 60).coerceIn(0, 23 * 60 + 59)
        set(value) = prefs.edit().putInt(KEY_QUIET_END_MIN, value.coerceIn(0, 23 * 60 + 59)).apply()

    var keepAliveForeground: Boolean
        get() = prefs.getBoolean(KEY_KEEP_ALIVE_FGS, true)
        set(value) = prefs.edit().putBoolean(KEY_KEEP_ALIVE_FGS, value).apply()

    // Dedicated settings for Bank & E-Wallet transaction notifications (separate from general apps)
    var bankSectionEnabled: Boolean
        get() = prefs.getBoolean(KEY_BANK_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_BANK_ENABLED, value).apply()

    var bankReadStyle: BankReadStyle
        get() = BankReadStyle.fromCode(
            prefs.getInt(KEY_BANK_READ_STYLE, BankReadStyle.AMOUNT_ONLY.code)
        )
        set(value) = prefs.edit().putInt(KEY_BANK_READ_STYLE, value.code).apply()

    var bankOnlyIncoming: Boolean
        get() = prefs.getBoolean(KEY_BANK_ONLY_INCOMING, false)
        set(value) = prefs.edit().putBoolean(KEY_BANK_ONLY_INCOMING, value).apply()

    var bankSkipPromos: Boolean
        get() = prefs.getBoolean(KEY_BANK_SKIP_PROMOS, true)
        set(value) = prefs.edit().putBoolean(KEY_BANK_SKIP_PROMOS, value).apply()

    /**
     * Seeds sensible initial defaults once (e.g., pre-marks Zalo as Important if installed)
     * without ever overwriting user choices later.
     */
    fun seedDefaultsIfNeeded(installedPackages: Set<String>) {
        if (prefs.getBoolean(KEY_SEEDED, false)) return
        val editor = prefs.edit().putBoolean(KEY_SEEDED, true)
        if ("com.zing.zalo" in installedPackages) {
            editor.putInt(priorityKey("com.zing.zalo"), AppPriority.IMPORTANT.code)
        }
        editor.apply()
    }

    fun getExplicitPriority(packageName: String): AppPriority? {
        val key = priorityKey(packageName)
        if (!prefs.contains(key)) return null
        return AppPriority.fromCode(prefs.getInt(key, AppPriority.NORMAL.code))
    }

    fun getEffectivePriority(packageName: String): AppPriority {
        return getExplicitPriority(packageName) ?: defaultUnlistedPriority
    }

    fun setAppPriority(packageName: String, priority: AppPriority) {
        prefs.edit().putInt(priorityKey(packageName), priority.code).apply()
    }

    fun countAppsByPriority(priority: AppPriority): Int {
        return prefs.all.entries.count { (k, v) ->
            k.startsWith(PREFIX_PRIORITY) && v == priority.code
        }
    }

    fun getCustomAlias(packageName: String): String? {
        return prefs.getString(aliasKey(packageName), null)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun setCustomAlias(packageName: String, alias: String?) {
        val cleaned = alias?.trim().orEmpty()
        val editor = prefs.edit()
        if (cleaned.isEmpty()) {
            editor.remove(aliasKey(packageName))
        } else {
            editor.putString(aliasKey(packageName), cleaned)
        }
        editor.apply()
    }

    /** Per-app read mode override when priority is IMPORTANT; null means follow global setting. */
    fun getAppReadModeOverride(packageName: String): ImportantReadMode? {
        val key = readModeKey(packageName)
        if (!prefs.contains(key)) return null
        return ImportantReadMode.fromCode(prefs.getInt(key, ImportantReadMode.SENDER_MESSAGE.code))
    }

    fun getEffectiveReadMode(packageName: String): ImportantReadMode {
        return getAppReadModeOverride(packageName) ?: importantReadMode
    }

    fun setAppReadModeOverride(packageName: String, mode: ImportantReadMode?) {
        val editor = prefs.edit()
        if (mode == null) {
            editor.remove(readModeKey(packageName))
        } else {
            editor.putInt(readModeKey(packageName), mode.code)
        }
        editor.apply()
    }

    private fun priorityKey(packageName: String) = "$PREFIX_PRIORITY$packageName"
    private fun aliasKey(packageName: String) = "$PREFIX_ALIAS$packageName"
    private fun readModeKey(packageName: String) = "$PREFIX_READ_MODE$packageName"

    companion object {
        private const val PREF_NAME = "doc_thong_bao_prefs"
        private const val KEY_SEEDED = "seeded_defaults_v1"
        private const val KEY_MASTER_ENABLED = "master_enabled"
        private const val KEY_DEFAULT_PRIORITY = "default_priority"
        private const val KEY_IMPORTANT_MODE = "important_read_mode"
        private const val KEY_DELAY_MS = "delay_after_ting_ms"
        private const val KEY_COOLDOWN_SEC = "cooldown_seconds"
        private const val KEY_SPEECH_RATE = "speech_rate"
        private const val KEY_SPEECH_PITCH = "speech_pitch"
        private const val KEY_AUDIO_CHANNEL = "audio_channel_mode"
        private const val KEY_RESPECT_SILENT = "respect_silent_vibrate"
        private const val KEY_RESPECT_DND = "respect_dnd"
        private const val KEY_SKIP_SCREEN_ON = "skip_when_screen_on"
        private const val KEY_ONLY_HEADPHONES = "only_when_headphones"
        private const val KEY_QUIET_HOURS_ENABLED = "quiet_hours_enabled"
        private const val KEY_QUIET_START_MIN = "quiet_start_min"
        private const val KEY_QUIET_END_MIN = "quiet_end_min"
        private const val KEY_KEEP_ALIVE_FGS = "keep_alive_foreground"
        private const val KEY_BANK_ENABLED = "bank_section_enabled"
        private const val KEY_BANK_READ_STYLE = "bank_read_style"
        private const val KEY_BANK_ONLY_INCOMING = "bank_only_incoming"
        private const val KEY_BANK_SKIP_PROMOS = "bank_skip_promos"
        private const val PREFIX_PRIORITY = "prio_"
        private const val PREFIX_ALIAS = "alias_"
        private const val PREFIX_READ_MODE = "readmode_"
    }
}
