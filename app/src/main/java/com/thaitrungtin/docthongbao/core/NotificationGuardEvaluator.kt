package com.thaitrungtin.docthongbao.core

import com.thaitrungtin.docthongbao.data.AppConditionOverrides
import com.thaitrungtin.docthongbao.data.ScreenCondition

data class GlobalGuardConfig(
    val screenCondition: ScreenCondition = ScreenCondition.BOTH,
    val respectSilentVibrate: Boolean = true,
    val respectDnd: Boolean = true,
    val onlyWhenHeadphonesConnected: Boolean = false,
    val quietHoursEnabled: Boolean = false
)

data class RuntimeEnvironment(
    val isInCall: Boolean,
    val isRingerNormal: Boolean,
    val isDndActive: Boolean,
    /** True only when the device is awake AND unlocked (lock screen dismissed). */
    val isPhoneUnlocked: Boolean,
    val isHeadphonesConnected: Boolean,
    val isWithinQuietHours: Boolean
)

/**
 * Pure runtime condition evaluator combining global rules with per-app overrides.
 */
object NotificationGuardEvaluator {

    fun blockReason(
        globalConfig: GlobalGuardConfig,
        appOverrides: AppConditionOverrides,
        env: RuntimeEnvironment
    ): String? {
        // Never talk over an active phone call or VoIP call.
        if (env.isInCall) {
            return "Đang có cuộc gọi"
        }

        val screenRule = appOverrides.screenCondition ?: globalConfig.screenCondition
        when (screenRule) {
            ScreenCondition.SCREEN_OFF_ONLY -> if (env.isPhoneUnlocked) return "Chỉ đọc khi khóa màn hình"
            ScreenCondition.SCREEN_ON_ONLY -> if (!env.isPhoneUnlocked) return "Chỉ đọc khi đã mở khóa"
            ScreenCondition.BOTH -> Unit
        }

        val respectSilent = appOverrides.respectSilent.resolve(globalConfig.respectSilentVibrate)
        if (respectSilent && !env.isRingerNormal) {
            return "Chế độ Im lặng / Rung"
        }

        val respectDnd = appOverrides.respectDnd.resolve(globalConfig.respectDnd)
        if (respectDnd && env.isDndActive) {
            return "Không làm phiền (DND)"
        }

        val onlyHeadphones = appOverrides.onlyHeadphones.resolve(globalConfig.onlyWhenHeadphonesConnected)
        if (onlyHeadphones && !env.isHeadphonesConnected) {
            return "Chưa kết nối tai nghe"
        }

        val respectQuiet = appOverrides.respectQuietHours.resolve(globalConfig.quietHoursEnabled)
        if (respectQuiet && env.isWithinQuietHours) {
            return "Trong giờ yên lặng"
        }

        return null
    }
}
