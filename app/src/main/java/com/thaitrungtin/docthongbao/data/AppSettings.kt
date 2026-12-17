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
            prefs.getInt(KEY_DEFAULT_PRIORITY, AppPriority.MUTED.code)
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

    var screenCondition: ScreenCondition
        get() {
            if (prefs.contains(KEY_SCREEN_CONDITION)) {
                return ScreenCondition.fromCode(prefs.getInt(KEY_SCREEN_CONDITION, ScreenCondition.BOTH.code))
            }
            // Seamless migration from legacy boolean skipWhenScreenOn
            return if (prefs.getBoolean(KEY_SKIP_SCREEN_ON, false)) {
                ScreenCondition.SCREEN_OFF_ONLY
            } else {
                ScreenCondition.BOTH
            }
        }
        set(value) = prefs.edit().putInt(KEY_SCREEN_CONDITION, value.code).apply()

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

    // Per-app Local VPN Network Blocker ("Chặn mạng / Ẩn thân") settings
    var netBlockEnabled: Boolean
        get() = prefs.getBoolean(KEY_NET_BLOCK_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_NET_BLOCK_ENABLED, value).apply()

    fun getNetBlockedPackages(): Set<String> {
        val stored = prefs.getStringSet(KEY_NET_BLOCK_PACKAGES, null) ?: return emptySet()
        return stored.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun isNetBlocked(packageName: String): Boolean =
        packageName in getNetBlockedPackages()

    fun setNetBlocked(packageName: String, blocked: Boolean) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val next = HashSet<String>(getNetBlockedPackages())
        if (blocked) next.add(pkg) else next.remove(pkg)
        prefs.edit().putStringSet(KEY_NET_BLOCK_PACKAGES, next).apply()
    }

    fun setNetBlockedPackages(packages: Set<String>) {
        val clean = packages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        prefs.edit().putStringSet(KEY_NET_BLOCK_PACKAGES, clean).apply()
    }

    /**
     * Apps pinned inside the "Chặn mạng" list so they stay visible even when individually unblocked.
     * Pinned-but-unblocked apps are NOT affected by the Master Stealth switch or Quick Tile.
     */
    fun getNetPinnedPackages(): Set<String> {
        val stored = prefs.getStringSet(KEY_NET_PINNED_PACKAGES, null) ?: return emptySet()
        return stored.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun isNetPinned(packageName: String): Boolean =
        packageName in getNetPinnedPackages()

    fun setNetPinned(packageName: String, pinned: Boolean) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val next = HashSet<String>(getNetPinnedPackages())
        if (pinned) next.add(pkg) else next.remove(pkg)
        prefs.edit().putStringSet(KEY_NET_PINNED_PACKAGES, next).apply()
    }

    // Auto-Dismiss Notifications ("Tự gạt thông báo sau X giây") — global & per-app
    var autoDismissSeconds: Int
        get() = prefs.getInt(KEY_AUTO_DISMISS_SEC, 0).coerceIn(0, 300)
        set(value) = prefs.edit().putInt(KEY_AUTO_DISMISS_SEC, value.coerceIn(0, 300)).apply()

    var autoDismissOnlyUnlocked: Boolean
        get() = prefs.getBoolean(KEY_AUTO_DISMISS_ONLY_UNLOCKED, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_DISMISS_ONLY_UNLOCKED, value).apply()

    /**
     * Per-app auto-dismiss override:
     * - `null`: follow global [autoDismissSeconds]
     * - `0`: explicitly never auto-dismiss (protect this app's notifications)
     * - `> 0`: auto-dismiss after this many seconds (even if global is OFF)
     */
    fun getAppAutoDismissSecondsOverride(packageName: String): Int? {
        val key = appAutoDismissSecKey(packageName)
        if (!prefs.contains(key)) return null
        return prefs.getInt(key, 0).coerceIn(0, 300)
    }

    fun setAppAutoDismissSecondsOverride(packageName: String, seconds: Int?) {
        val editor = prefs.edit()
        if (seconds == null) {
            editor.remove(appAutoDismissSecKey(packageName))
        } else {
            editor.putInt(appAutoDismissSecKey(packageName), seconds.coerceIn(0, 300))
        }
        editor.apply()
    }

    fun getAppAutoDismissOnlyUnlockedOverride(packageName: String): TriStateOverride {
        return TriStateOverride.fromCode(
            prefs.getInt(appAutoDismissUnlockedKey(packageName), TriStateOverride.INHERIT.code)
        )
    }

    fun setAppAutoDismissOnlyUnlockedOverride(packageName: String, value: TriStateOverride) {
        val editor = prefs.edit()
        putTriState(editor, appAutoDismissUnlockedKey(packageName), value)
        editor.apply()
    }

    fun countAppsWithAutoDismissOverride(): Int {
        val pkgs = HashSet<String>()
        for (key in prefs.all.keys) {
            when {
                key.startsWith(PREFIX_APP_AUTO_DISMISS_SEC) ->
                    pkgs.add(key.removePrefix(PREFIX_APP_AUTO_DISMISS_SEC))
                key.startsWith(PREFIX_APP_AUTO_DISMISS_UNLOCKED) ->
                    pkgs.add(key.removePrefix(PREFIX_APP_AUTO_DISMISS_UNLOCKED))
            }
        }
        return pkgs.size
    }

    fun hasAnyActiveAutoDismissRule(): Boolean {
        if (autoDismissSeconds > 0) return true
        return prefs.all.entries.any { (key, value) ->
            key.startsWith(PREFIX_APP_AUTO_DISMISS_SEC) && (value as? Int ?: 0) > 0
        }
    }

    /**
     * Ensures default unlisted apps are muted (user explicitly opts in per app)
     * while preserving any per-app rules the user already configured.
     */
    fun seedDefaultsIfNeeded(installedPackages: Set<String>) {
        if (prefs.getBoolean(KEY_DEFAULT_MUTED_MIGRATED, false)) return
        prefs.edit()
            .putBoolean(KEY_DEFAULT_MUTED_MIGRATED, true)
            .putInt(KEY_DEFAULT_PRIORITY, AppPriority.MUTED.code)
            .apply()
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

    fun getAppConditionOverrides(packageName: String): AppConditionOverrides {
        val screenKey = appScreenKey(packageName)
        val screen = if (prefs.contains(screenKey)) {
            ScreenCondition.fromCode(prefs.getInt(screenKey, ScreenCondition.BOTH.code))
        } else {
            null
        }
        val silent = TriStateOverride.fromCode(
            prefs.getInt(appSilentKey(packageName), TriStateOverride.INHERIT.code)
        )
        val dnd = TriStateOverride.fromCode(
            prefs.getInt(appDndKey(packageName), TriStateOverride.INHERIT.code)
        )
        val headphones = TriStateOverride.fromCode(
            prefs.getInt(appHeadphonesKey(packageName), TriStateOverride.INHERIT.code)
        )
        val quiet = TriStateOverride.fromCode(
            prefs.getInt(appQuietKey(packageName), TriStateOverride.INHERIT.code)
        )
        val delayKey = appDelayKey(packageName)
        val delay = if (prefs.contains(delayKey)) {
            prefs.getLong(delayKey, delayAfterTingMs).coerceIn(0L, 3000L)
        } else {
            null
        }
        return AppConditionOverrides(
            screenCondition = screen,
            respectSilent = silent,
            respectDnd = dnd,
            onlyHeadphones = headphones,
            respectQuietHours = quiet,
            delayMsOverride = delay
        )
    }

    fun setAppConditionOverrides(packageName: String, overrides: AppConditionOverrides) {
        val editor = prefs.edit()
        if (overrides.screenCondition == null) {
            editor.remove(appScreenKey(packageName))
        } else {
            editor.putInt(appScreenKey(packageName), overrides.screenCondition.code)
        }
        putTriState(editor, appSilentKey(packageName), overrides.respectSilent)
        putTriState(editor, appDndKey(packageName), overrides.respectDnd)
        putTriState(editor, appHeadphonesKey(packageName), overrides.onlyHeadphones)
        putTriState(editor, appQuietKey(packageName), overrides.respectQuietHours)
        if (overrides.delayMsOverride == null) {
            editor.remove(appDelayKey(packageName))
        } else {
            editor.putLong(appDelayKey(packageName), overrides.delayMsOverride.coerceIn(0L, 3000L))
        }
        editor.apply()
    }

    fun clearAppConditionOverrides(packageName: String) {
        prefs.edit()
            .remove(appScreenKey(packageName))
            .remove(appSilentKey(packageName))
            .remove(appDndKey(packageName))
            .remove(appHeadphonesKey(packageName))
            .remove(appQuietKey(packageName))
            .remove(appDelayKey(packageName))
            .remove(appAutoDismissSecKey(packageName))
            .remove(appAutoDismissUnlockedKey(packageName))
            .apply()
    }

    private fun putTriState(
        editor: SharedPreferences.Editor,
        key: String,
        value: TriStateOverride
    ) {
        if (value == TriStateOverride.INHERIT) editor.remove(key) else editor.putInt(key, value.code)
    }

    private fun priorityKey(packageName: String) = "$PREFIX_PRIORITY$packageName"
    private fun aliasKey(packageName: String) = "$PREFIX_ALIAS$packageName"
    private fun readModeKey(packageName: String) = "$PREFIX_READ_MODE$packageName"
    private fun appScreenKey(packageName: String) = "${PREFIX_APP_SCREEN}$packageName"
    private fun appSilentKey(packageName: String) = "${PREFIX_APP_SILENT}$packageName"
    private fun appDndKey(packageName: String) = "${PREFIX_APP_DND}$packageName"
    private fun appHeadphonesKey(packageName: String) = "${PREFIX_APP_HEADPHONES}$packageName"
    private fun appQuietKey(packageName: String) = "${PREFIX_APP_QUIET}$packageName"
    private fun appDelayKey(packageName: String) = "${PREFIX_APP_DELAY}$packageName"
    private fun appAutoDismissSecKey(packageName: String) = "${PREFIX_APP_AUTO_DISMISS_SEC}$packageName"
    private fun appAutoDismissUnlockedKey(packageName: String) = "${PREFIX_APP_AUTO_DISMISS_UNLOCKED}$packageName"

    companion object {
        private const val PREF_NAME = "doc_thong_bao_prefs"
        private const val KEY_DEFAULT_MUTED_MIGRATED = "default_muted_v141"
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
        private const val KEY_SCREEN_CONDITION = "screen_condition"
        private const val KEY_ONLY_HEADPHONES = "only_when_headphones"
        private const val KEY_QUIET_HOURS_ENABLED = "quiet_hours_enabled"
        private const val KEY_QUIET_START_MIN = "quiet_start_min"
        private const val KEY_QUIET_END_MIN = "quiet_end_min"
        private const val KEY_KEEP_ALIVE_FGS = "keep_alive_foreground"
        private const val KEY_BANK_ENABLED = "bank_section_enabled"
        private const val KEY_BANK_READ_STYLE = "bank_read_style"
        private const val KEY_BANK_ONLY_INCOMING = "bank_only_incoming"
        private const val KEY_BANK_SKIP_PROMOS = "bank_skip_promos"
        private const val KEY_NET_BLOCK_ENABLED = "net_block_enabled"
        private const val KEY_NET_BLOCK_PACKAGES = "net_block_packages"
        private const val KEY_NET_PINNED_PACKAGES = "net_pinned_packages"
        private const val KEY_AUTO_DISMISS_SEC = "auto_dismiss_seconds"
        private const val KEY_AUTO_DISMISS_ONLY_UNLOCKED = "auto_dismiss_only_unlocked"
        private const val PREFIX_PRIORITY = "prio_"
        private const val PREFIX_ALIAS = "alias_"
        private const val PREFIX_READ_MODE = "readmode_"
        private const val PREFIX_APP_SCREEN = "appscr_"
        private const val PREFIX_APP_SILENT = "appsil_"
        private const val PREFIX_APP_DND = "appdnd_"
        private const val PREFIX_APP_HEADPHONES = "apphp_"
        private const val PREFIX_APP_QUIET = "appqt_"
        private const val PREFIX_APP_DELAY = "appdly_"
        private const val PREFIX_APP_AUTO_DISMISS_SEC = "appadsec_"
        private const val PREFIX_APP_AUTO_DISMISS_UNLOCKED = "appadulk_"
    }
}
