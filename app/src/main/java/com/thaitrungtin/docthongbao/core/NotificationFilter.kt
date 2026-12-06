package com.thaitrungtin.docthongbao.core

import com.thaitrungtin.docthongbao.data.AppPriority

data class FilterInput(
    val packageName: String,
    val ownPackageName: String,
    val isOngoing: Boolean,
    val isForegroundService: Boolean,
    val isGroupSummary: Boolean,
    val hasProgress: Boolean,
    val category: String?,
    val importance: Int?,
    val explicitPriority: AppPriority?
)

object NotificationFilter {

    // Matches NotificationManager.IMPORTANCE_DEFAULT (3) without requiring Android framework in unit tests.
    const val IMPORTANCE_DEFAULT = 3

    private val IGNORED_CATEGORIES: Set<String> = setOf(
        "transport",   // Notification.CATEGORY_TRANSPORT (music/media playback)
        "progress",    // Notification.CATEGORY_PROGRESS (downloads/uploads)
        "service",     // Notification.CATEGORY_SERVICE (background service)
        "sys",         // Notification.CATEGORY_SYSTEM
        "navigation",  // Notification.CATEGORY_NAVIGATION (turn-by-turn GPS)
        "status",      // Notification.CATEGORY_STATUS
        "call"         // Notification.CATEGORY_CALL (phone already rings)
    )

    val DEFAULT_IGNORED_SYSTEM_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.providers.downloads",
        "com.android.vending",
        "com.android.settings",
        "com.android.incallui",
        "com.samsung.android.incallui",
        "com.google.android.dialer",
        "com.android.dialer",
        "com.google.android.gms",
        "com.miui.securitycenter",
        "com.coloros.safecenter"
    )

    /**
     * Returns null if the notification should proceed, or a concise Vietnamese skip reason if filtered out.
     */
    fun skipReason(input: FilterInput): String? {
        if (input.packageName == input.ownPackageName) return "Thông báo nội bộ"
        if (input.isOngoing) return "Thông báo đang chạy liên tục"
        if (input.isForegroundService) return "Dịch vụ chạy nền"
        if (input.isGroupSummary) return "Nhóm tóm tắt"
        if (input.hasProgress) return "Thanh tiến trình"

        if (input.category != null && input.category in IGNORED_CATEGORIES) {
            return "Loại hệ thống (${input.category})"
        }

        // Silent / low-importance channels do not make a notification "ting" sound.
        if (input.importance != null && input.importance < IMPORTANCE_DEFAULT) {
            return "Kênh im lặng / ưu tiên thấp"
        }

        // Ignore noisy OS packages unless the user explicitly opted them in.
        if (input.explicitPriority == null && input.packageName in DEFAULT_IGNORED_SYSTEM_PACKAGES) {
            return "Ứng dụng hệ thống mặc định bỏ qua"
        }

        return null
    }

    private val NOISY_TITLE_PHRASES = listOf(
        "bong bóng chat đang bật",
        "chat heads active",
        "đang hiển thị trên ứng dụng khác",
        "displaying over other apps"
    )

    fun isNoisyStatusTitle(title: String?): Boolean {
        val lower = title?.trim()?.lowercase() ?: return false
        return NOISY_TITLE_PHRASES.any { lower.contains(it) }
    }

    /**
     * Checks whether [currentMinuteOfDay] (0..1439) falls inside [startMinute]..[endMinute].
     * Properly handles overnight ranges (e.g. 22:00 -> 07:00) and same-day ranges (e.g. 12:00 -> 13:30).
     */
    fun isWithinQuietHours(
        currentMinuteOfDay: Int,
        startMinute: Int,
        endMinute: Int
    ): Boolean {
        if (startMinute == endMinute) return false
        return if (startMinute < endMinute) {
            currentMinuteOfDay in startMinute until endMinute
        } else {
            // Wraps past midnight (e.g., 22:00 to 07:00)
            currentMinuteOfDay >= startMinute || currentMinuteOfDay < endMinute
        }
    }
}
