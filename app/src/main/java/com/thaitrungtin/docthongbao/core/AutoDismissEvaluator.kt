package com.thaitrungtin.docthongbao.core

import com.thaitrungtin.docthongbao.data.TriStateOverride

data class AutoDismissInput(
    val packageName: String,
    val ownPackageName: String,
    val globalSeconds: Int,
    val perAppOverrideSeconds: Int?,
    val globalOnlyUnlocked: Boolean,
    val perAppOnlyUnlockedOverride: TriStateOverride = TriStateOverride.INHERIT,
    val isPhoneUnlocked: Boolean,
    val isClearable: Boolean,
    val isOngoing: Boolean,
    val isForegroundService: Boolean,
    val isGroupSummary: Boolean,
    val hasProgress: Boolean,
    val category: String?
)

/**
 * Pure-Kotlin decision engine for Auto-Dismiss Notifications after X seconds ("Tự gạt thông báo").
 *
 * Supports BOTH:
 * 1. Global timer + per-app exception override (null = inherit global, 0 = protect/never dismiss,
 *    >0 = custom seconds even when global is OFF).
 * 2. Screen lock condition: only dismiss when unlocked vs also dismiss on lockscreen (global switch
 *    + optional per-app override).
 *
 * Strictly protects calls, alarms, timers, active media, downloads/progress, navigation,
 * ongoing/foreground services, group summaries, and core system packages.
 * 100% JVM unit-testable.
 */
object AutoDismissEvaluator {

    val PRESET_SECONDS: IntArray = intArrayOf(0, 3, 5, 10, 15, 30, 60)

    const val MAX_SECONDS: Int = 300

    private val PROTECTED_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.incallui",
        "com.android.deskclock",
        "com.google.android.deskclock",
        "com.android.providers.downloads",
        "com.miui.securitycenter",
        "com.miui.powerkeeper"
    )

    private val PROTECTED_CATEGORIES: Set<String> = setOf(
        "call",
        "alarm",
        "transport",
        "progress",
        "service",
        "sys",
        "navigation",
        "stopwatch",
        "missed_call",
        "voicemail"
    )

    fun isProtectedPackage(packageName: String, ownPackageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty() || pkg == ownPackageName) return true
        return pkg in PROTECTED_PACKAGES
    }

    /**
     * Resolves effective auto-dismiss timeout in seconds:
     * - [perAppOverrideSeconds] == null -> inherit [globalSeconds]
     * - [perAppOverrideSeconds] <= 0 -> explicitly disabled / protected for this app (returns 0)
     * - [perAppOverrideSeconds] > 0 -> custom seconds for this app (even if global is 0)
     */
    fun resolveEffectiveSeconds(globalSeconds: Int, perAppOverrideSeconds: Int?): Int {
        val raw = perAppOverrideSeconds ?: globalSeconds
        return raw.coerceIn(0, MAX_SECONDS)
    }

    fun resolveEffectiveOnlyUnlocked(
        globalOnlyUnlocked: Boolean,
        perAppOnlyUnlockedOverride: TriStateOverride
    ): Boolean = perAppOnlyUnlockedOverride.resolve(globalOnlyUnlocked)

    /**
     * Returns delay in milliseconds if the notification should be auto-dismissed,
     * or `null` if it must NOT be dismissed.
     */
    fun resolveDelayMs(input: AutoDismissInput): Long? {
        val seconds = resolveEffectiveSeconds(input.globalSeconds, input.perAppOverrideSeconds)
        if (seconds <= 0) return null

        if (isProtectedPackage(input.packageName, input.ownPackageName)) return null
        if (!input.isClearable) return null
        if (input.isOngoing || input.isForegroundService || input.isGroupSummary) return null
        if (input.hasProgress) return null

        val cat = input.category?.trim()?.lowercase()
        if (!cat.isNullOrEmpty() && cat in PROTECTED_CATEGORIES) return null

        val onlyUnlocked = resolveEffectiveOnlyUnlocked(
            input.globalOnlyUnlocked,
            input.perAppOnlyUnlockedOverride
        )
        if (onlyUnlocked && !input.isPhoneUnlocked) return null

        return seconds * 1000L
    }

    fun formatSecondsLabel(seconds: Int): String =
        if (seconds <= 0) "Tắt" else "$seconds giây"

    fun formatPerAppLabel(overrideSeconds: Int?, globalSeconds: Int): String = when {
        overrideSeconds == null -> "Theo chung (${formatSecondsLabel(globalSeconds)})"
        overrideSeconds <= 0 -> "Không gạt (giữ lại)"
        else -> "$overrideSeconds giây"
    }

    fun formatPerAppBadge(overrideSeconds: Int?): String? = when {
        overrideSeconds == null -> null
        overrideSeconds <= 0 -> "Giữ t.báo"
        else -> "Tự gạt ${overrideSeconds}s"
    }
}
