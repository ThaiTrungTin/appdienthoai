package com.thaitrungtin.docthongbao.core

enum class TimeOfDaySlot(val isDark: Boolean, val labelVi: String) {
    DAWN(false, "Bình minh"),
    DAY(false, "Ban ngày"),
    DUSK(true, "Hoàng hôn"),
    NIGHT(true, "Ban đêm")
}

/**
 * Pure-Kotlin semantic color palette (ARGB ints, zero Android dependencies -> JVM unit-testable).
 * Provides clear visual alert levels for Phone Battery, Battery Temperature, RAM, Storage, and Headset.
 */
object WidgetColorPalette {

    fun timeOfDaySlot(hourOfDay: Int): TimeOfDaySlot = when (hourOfDay) {
        in 5..7 -> TimeOfDaySlot.DAWN
        in 8..16 -> TimeOfDaySlot.DAY
        in 17..18 -> TimeOfDaySlot.DUSK
        else -> TimeOfDaySlot.NIGHT
    }

    const val RED_LIGHT = 0xFFDC2626.toInt()
    const val RED_DARK = 0xFFF87171.toInt()

    const val AMBER_LIGHT = 0xFFD97706.toInt()
    const val AMBER_DARK = 0xFFFBBF24.toInt()

    const val GREEN_LIGHT = 0xFF16A34A.toInt()
    const val GREEN_DARK = 0xFF4ADE80.toInt()

    const val SKY_LIGHT = 0xFF0284C7.toInt()
    const val SKY_DARK = 0xFF38BDF8.toInt()

    const val BLUE_LIGHT = 0xFF2563EB.toInt()
    const val BLUE_DARK = 0xFF60A5FA.toInt()

    const val TEAL_LIGHT = 0xFF0D9488.toInt()
    const val TEAL_DARK = 0xFF2DD4BF.toInt()

    const val MUTED_LIGHT = 0xFF94A3B8.toInt()
    const val MUTED_DARK = 0xFF64748B.toInt()

    const val TRACK_LIGHT = 0x2B64748B
    const val TRACK_DARK = 0x3D94A3B8

    fun batteryColor(percent: Int, isDark: Boolean): Int = when {
        percent <= 20 -> if (isDark) RED_DARK else RED_LIGHT
        percent <= 45 -> if (isDark) AMBER_DARK else AMBER_LIGHT
        else -> if (isDark) GREEN_DARK else GREEN_LIGHT
    }

    fun temperatureColor(tempCelsius: Float, isDark: Boolean): Int = when {
        tempCelsius < 34.0f -> if (isDark) SKY_DARK else SKY_LIGHT
        tempCelsius < 38.0f -> if (isDark) GREEN_DARK else GREEN_LIGHT
        tempCelsius < 40.5f -> if (isDark) AMBER_DARK else AMBER_LIGHT
        else -> if (isDark) RED_DARK else RED_LIGHT
    }

    fun ramColor(percent: Int, isDark: Boolean): Int = when {
        percent < 65 -> if (isDark) BLUE_DARK else BLUE_LIGHT
        percent <= 82 -> if (isDark) AMBER_DARK else AMBER_LIGHT
        else -> if (isDark) RED_DARK else RED_LIGHT
    }

    fun storageColor(percent: Int, isDark: Boolean): Int = when {
        percent < 75 -> if (isDark) TEAL_DARK else TEAL_LIGHT
        percent <= 89 -> if (isDark) AMBER_DARK else AMBER_LIGHT
        else -> if (isDark) RED_DARK else RED_LIGHT
    }

    fun headsetColor(connected: Boolean, percent: Int?, isDark: Boolean): Int {
        if (!connected) return if (isDark) MUTED_DARK else MUTED_LIGHT
        if (percent != null) return batteryColor(percent, isDark)
        return if (isDark) BLUE_DARK else BLUE_LIGHT
    }

    /**
     * Semantic color for charging wattage icon & readout:
     * >= 30W: Turbo / HyperCharge (Electric Sky Blue)
     * 15..29W: Fast Charge (Green)
     * 1..14W (or unknown): Standard / Slow Charge (Amber)
     */
    fun chargingPowerColor(watts: Int?, isDark: Boolean): Int = when {
        watts != null && watts >= 30 -> if (isDark) SKY_DARK else SKY_LIGHT
        watts != null && watts >= 15 -> if (isDark) GREEN_DARK else GREEN_LIGHT
        else -> if (isDark) AMBER_DARK else AMBER_LIGHT
    }

    fun trackColor(isDark: Boolean): Int = if (isDark) TRACK_DARK else TRACK_LIGHT
}
