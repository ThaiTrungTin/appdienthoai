package com.thaitrungtin.docthongbao.widget

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

enum class GaugeIconType {
    PHONE,
    HEADSET,
    HEADSET_OFF,
    RAM,
    STORAGE
}

/**
 * Draws ultra-crisp, dynamic-colored rounded progress bars, 270-degree open-bottom circular gauges
 * (matching modern HyperOS / iOS circular battery rings), and a Wind Compass dial onto lightweight
 * Bitmaps for 100% consistent RemoteViews rendering on every launcher.
 */
object WidgetGraphicRenderer {

    fun renderProgressBarBitmap(
        percent: Int,
        fillColor: Int,
        trackColor: Int,
        widthPx: Int = 240,
        heightPx: Int = 12
    ): Bitmap {
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val radius = heightPx / 2f

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trackColor
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat()),
            radius,
            radius,
            trackPaint
        )

        val clamped = percent.coerceIn(0, 100)
        if (clamped > 0) {
            val fillWidth = (widthPx * (clamped / 100f)).coerceAtLeast(heightPx.toFloat())
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fillColor
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(
                RectF(0f, 0f, fillWidth, heightPx.toFloat()),
                radius,
                radius,
                fillPaint
            )
        }
        return bmp
    }

    /**
     * Renders a crisp 270-degree open-bottom circular arc gauge (like the user's reference):
     * - Rounded arc track + dynamic-colored progress arc
     * - Crisp centered icon (Phone / Headset / RAM / ROM) with optional charging lightning badge
     * - Percentage text nested cleanly inside the bottom open gap (e.g. "34%", "100%", "--")
     */
    fun renderCircularGaugeBitmap(
        percent: Int,
        valueText: String,
        iconType: GaugeIconType,
        accentColor: Int,
        trackColor: Int,
        isDark: Boolean,
        isCharging: Boolean = false,
        chargingBoltColor: Int = Color.parseColor("#F59E0B"),
        sizePx: Int = 128
    ): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = sizePx / 2f
        val cy = sizePx * 0.48f
        val strokeW = sizePx * 0.088f
        val radius = sizePx * 0.38f
        val arcBounds = RectF(cx - radius, cy - radius, cx + radius, cy + radius)

        // 1. Background 270° open-bottom arc (start 135°, sweep 270° -> open gap centered at bottom 90°)
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trackColor
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawArc(arcBounds, 135f, 270f, false, trackPaint)

        // 2. Active progress arc
        val clamped = percent.coerceIn(0, 100)
        if (clamped > 0) {
            val sweep = (270f * (clamped / 100f)).coerceAtLeast(6f)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                style = Paint.Style.STROKE
                strokeWidth = strokeW
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawArc(arcBounds, 135f, sweep, false, fillPaint)
        }

        // 3. Center symbol / icon
        val iconColor = if (isDark) Color.parseColor("#E5E7EB") else Color.parseColor("#1F2937")
        when (iconType) {
            GaugeIconType.PHONE -> drawPhoneIcon(canvas, cx, cy - sizePx * 0.01f, sizePx * 0.19f, iconColor, isCharging, chargingBoltColor)
            GaugeIconType.HEADSET -> drawHeadsetIcon(canvas, cx, cy - sizePx * 0.01f, sizePx * 0.19f, accentColor, crossedOut = false)
            GaugeIconType.HEADSET_OFF -> drawHeadsetIcon(canvas, cx, cy - sizePx * 0.01f, sizePx * 0.19f, accentColor, crossedOut = true)
            GaugeIconType.RAM -> drawCenterBadgeText(canvas, cx, cy + sizePx * 0.045f, "RAM", sizePx * 0.175f, iconColor)
            GaugeIconType.STORAGE -> drawCenterBadgeText(canvas, cx, cy + sizePx * 0.045f, "ROM", sizePx * 0.175f, iconColor)
        }

        // 4. Value text inside bottom open gap
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (clamped > 0) accentColor else (if (isDark) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280"))
            textSize = if (valueText.length >= 4) sizePx * 0.175f else sizePx * 0.195f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(valueText, cx, sizePx * 0.93f, valuePaint)

        return bmp
    }

    private fun drawPhoneIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        halfH: Float,
        color: Int,
        isCharging: Boolean,
        boltColor: Int
    ) {
        val halfW = halfH * 0.62f
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = halfH * 0.17f
        }
        val body = RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        canvas.drawRoundRect(body, halfH * 0.22f, halfH * 0.22f, strokePaint)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            strokeWidth = halfH * 0.12f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(cx - halfW * 0.35f, cy - halfH * 0.66f, cx + halfW * 0.35f, cy - halfH * 0.66f, linePaint)

        if (isCharging) {
            val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = boltColor
                style = Paint.Style.FILL
            }
            val bw = halfW * 0.58f
            val bh = halfH * 0.52f
            val path = Path().apply {
                moveTo(cx + bw * 0.15f, cy - bh * 0.72f)
                lineTo(cx - bw * 0.75f, cy + bh * 0.14f)
                lineTo(cx - bw * 0.05f, cy + bh * 0.14f)
                lineTo(cx - bw * 0.25f, cy + bh * 0.88f)
                lineTo(cx + bw * 0.75f, cy - bh * 0.08f)
                lineTo(cx + bw * 0.05f, cy - bh * 0.08f)
                close()
            }
            canvas.drawPath(path, boltPaint)
        } else {
            canvas.drawLine(cx - halfW * 0.32f, cy + halfH * 0.66f, cx + halfW * 0.32f, cy + halfH * 0.66f, linePaint)
        }
    }

    private fun drawHeadsetIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        color: Int,
        crossedOut: Boolean
    ) {
        val archPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = r * 0.20f
            strokeCap = Paint.Cap.ROUND
        }
        val archRect = RectF(cx - r * 0.85f, cy - r * 0.85f, cx + r * 0.85f, cy + r * 0.85f)
        canvas.drawArc(archRect, 180f, 180f, false, archPaint)

        val cupPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        val cupW = r * 0.38f
        val cupH = r * 0.76f
        val cupTop = cy - r * 0.02f
        val leftCup = RectF(cx - r * 0.95f, cupTop, cx - r * 0.95f + cupW, cupTop + cupH)
        val rightCup = RectF(cx + r * 0.95f - cupW, cupTop, cx + r * 0.95f, cupTop + cupH)
        canvas.drawRoundRect(leftCup, cupW * 0.45f, cupW * 0.45f, cupPaint)
        canvas.drawRoundRect(rightCup, cupW * 0.45f, cupW * 0.45f, cupPaint)

        if (crossedOut) {
            val slashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeWidth = r * 0.20f
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(cx - r * 0.95f, cy - r * 0.85f, cx + r * 0.95f, cy + r * 0.85f, slashPaint)
        }
    }

    private fun drawCenterBadgeText(
        canvas: Canvas,
        cx: Float,
        baselineY: Float,
        label: String,
        textSizePx: Float,
        color: Int
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = textSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(label, cx, baselineY, paint)
    }

    /**
     * Renders a crisp Wind Compass dial with Vietnamese cardinal letters (B · Đ · N · T),
     * fine radial ticks, exact wind direction arrow, and center wind speed (km/h).
     */
    fun renderWindCompassBitmap(
        windDirectionDeg: Int,
        windSpeedKmh: Float,
        isDark: Boolean,
        sizePx: Int = 136
    ): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val outerR = sizePx * 0.45f

        val tickMinorColor = if (isDark) Color.parseColor("#475569") else Color.parseColor("#CBD5E1")
        val tickMajorColor = if (isDark) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")
        val cardinalColor = if (isDark) Color.parseColor("#CBD5E1") else Color.parseColor("#475569")
        val centerBgColor = if (isDark) Color.parseColor("#1E293B") else Color.parseColor("#F1F5F9")
        val centerStrokeColor = if (isDark) Color.parseColor("#334155") else Color.parseColor("#CBD5E1")
        val textPrimary = if (isDark) Color.parseColor("#F8FAFC") else Color.parseColor("#0F172A")
        val textSecondary = if (isDark) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")
        val arrowColor = if (isDark) Color.parseColor("#38BDF8") else Color.parseColor("#2563EB")

        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
        }

        for (i in 0 until 36) {
            val angleRad = Math.toRadians((i * 10 - 90).toDouble())
            val isCardinal = (i % 9 == 0)
            tickPaint.color = if (isCardinal) tickMajorColor else tickMinorColor
            tickPaint.strokeWidth = if (isCardinal) 2.7f else 1.6f
            val innerR = if (isCardinal) outerR - 11f else outerR - 7f
            val x1 = cx + (innerR * cos(angleRad)).toFloat()
            val y1 = cy + (innerR * sin(angleRad)).toFloat()
            val x2 = cx + (outerR * cos(angleRad)).toFloat()
            val y2 = cy + (outerR * sin(angleRad)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, tickPaint)
        }

        val fromDeg = ((windDirectionDeg % 360) + 360) % 360
        val toDeg = (fromDeg + 180) % 360
        val fromRad = Math.toRadians((fromDeg - 90).toDouble())
        val toRad = Math.toRadians((toDeg - 90).toDouble())

        val tailR = outerR - 3f
        val tipR = outerR - 2f
        val tailX = cx + (tailR * cos(fromRad)).toFloat()
        val tailY = cy + (tailR * sin(fromRad)).toFloat()
        val tipX = cx + (tipR * cos(toRad)).toFloat()
        val tipY = cy + (tipR * sin(toRad)).toFloat()

        val arrowLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = arrowColor
            strokeWidth = 3.0f
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }
        canvas.drawLine(tailX, tailY, tipX, tipY, arrowLinePaint)

        val tailFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDark) Color.parseColor("#0F172A") else Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(tailX, tailY, 4.6f, tailFillPaint)
        canvas.drawCircle(tailX, tailY, 4.6f, arrowLinePaint)

        val headLen = 11.5f
        val headWing = Math.toRadians(28.0)
        val leftX = tipX - (headLen * cos(toRad - headWing)).toFloat()
        val leftY = tipY - (headLen * sin(toRad - headWing)).toFloat()
        val rightX = tipX - (headLen * cos(toRad + headWing)).toFloat()
        val rightY = tipY - (headLen * sin(toRad + headWing)).toFloat()
        val arrowHeadPath = Path().apply {
            moveTo(tipX, tipY)
            lineTo(leftX, leftY)
            lineTo(rightX, rightY)
            close()
        }
        val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = arrowColor
            style = Paint.Style.FILL
        }
        canvas.drawPath(arrowHeadPath, arrowFillPaint)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = cardinalColor
            textSize = 13.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val fm = labelPaint.fontMetrics
        val textHalfH = (fm.descent - fm.ascent) / 2f - fm.descent
        val labelR = outerR - 18.5f
        canvas.drawText("B", cx, cy - labelR + textHalfH, labelPaint)
        canvas.drawText("N", cx, cy + labelR + textHalfH, labelPaint)
        canvas.drawText("Đ", cx + labelR, cy + textHalfH, labelPaint)
        canvas.drawText("T", cx - labelR, cy + textHalfH, labelPaint)

        val centerR = sizePx * 0.21f
        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = centerBgColor
            style = Paint.Style.FILL
        }
        val discStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = centerStrokeColor
            strokeWidth = 1.5f
            style = Paint.Style.STROKE
        }
        canvas.drawCircle(cx, cy, centerR, discPaint)
        canvas.drawCircle(cx, cy, centerR, discStrokePaint)

        val speedText = if (windSpeedKmh >= 10f) {
            String.format(Locale.US, "%.0f", windSpeedKmh)
        } else {
            String.format(Locale.US, "%.1f", windSpeedKmh)
        }
        val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            textSize = 19f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(speedText, cx, cy + 2f, speedPaint)

        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textSecondary
            textSize = 10.5f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("km/h", cx, cy + 14.5f, unitPaint)

        return bmp
    }

    /**
     * Center-crops an album artwork bitmap into a sleek rounded square, or draws a minimalist
     * rounded music-note placeholder when no artwork is published by the player app.
     */
    fun renderRoundedArtworkBitmap(
        source: Bitmap?,
        sizePx: Int = 112,
        cornerRadiusPx: Float = 24f,
        isDark: Boolean = true
    ): Bitmap {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())

        if (source != null && source.width > 0 && source.height > 0 && !source.isRecycled) {
            val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val scale = maxOf(sizePx.toFloat() / source.width, sizePx.toFloat() / source.height)
            val dx = (sizePx - source.width * scale) * 0.5f
            val dy = (sizePx - source.height * scale) * 0.5f
            val matrix = Matrix().apply {
                setScale(scale, scale)
                postTranslate(dx, dy)
            }
            shader.setLocalMatrix(matrix)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, paint)
            return out
        }

        // Minimalist rounded fallback tile with centered music note
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDark) Color.parseColor("#1E293B") else Color.parseColor("#E2E8F0")
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, bgPaint)

        val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDark) Color.parseColor("#38BDF8") else Color.parseColor("#2563EB")
            style = Paint.Style.FILL
        }
        val s = sizePx.toFloat()
        canvas.drawCircle(s * 0.42f, s * 0.68f, s * 0.11f, notePaint)
        canvas.drawRect(s * 0.49f, s * 0.28f, s * 0.56f, s * 0.68f, notePaint)
        val flagPath = Path().apply {
            moveTo(s * 0.54f, s * 0.28f)
            lineTo(s * 0.74f, s * 0.36f)
            lineTo(s * 0.74f, s * 0.46f)
            lineTo(s * 0.54f, s * 0.38f)
            close()
        }
        canvas.drawPath(flagPath, notePaint)
        return out
    }
}
