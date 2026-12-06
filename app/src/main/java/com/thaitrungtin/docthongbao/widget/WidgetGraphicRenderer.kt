package com.thaitrungtin.docthongbao.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws ultra-crisp, dynamic-colored rounded progress bars and a Xiaomi-inspired Wind Compass dial
 * directly onto lightweight Bitmaps for 100% consistent RemoteViews rendering on every launcher.
 */
object WidgetGraphicRenderer {

    fun renderProgressBarBitmap(
        percent: Int,
        fillColor: Int,
        trackColor: Int,
        widthPx: Int = 260,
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
     * Renders a crisp Wind Compass dial with Vietnamese cardinal letters (B · Đ · N · T),
     * fine radial ticks, exact wind direction arrow, and center wind speed (km/h).
     */
    fun renderWindCompassBitmap(
        windDirectionDeg: Int,
        windSpeedKmh: Float,
        isDark: Boolean,
        sizePx: Int = 152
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

        // 1. 36 fine radial compass ticks
        for (i in 0 until 36) {
            val angleRad = Math.toRadians((i * 10 - 90).toDouble())
            val isCardinal = (i % 9 == 0)
            tickPaint.color = if (isCardinal) tickMajorColor else tickMinorColor
            tickPaint.strokeWidth = if (isCardinal) 3.0f else 1.8f
            val innerR = if (isCardinal) outerR - 12f else outerR - 8f
            val x1 = cx + (innerR * cos(angleRad)).toFloat()
            val y1 = cy + (innerR * sin(angleRad)).toFloat()
            val x2 = cx + (outerR * cos(angleRad)).toFloat()
            val y2 = cy + (outerR * sin(angleRad)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, tickPaint)
        }

        // 2. Wind direction arrow (meteorological convention: wind blows FROM windDirectionDeg -> toward +180°)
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
            strokeWidth = 3.4f
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }
        canvas.drawLine(tailX, tailY, tipX, tipY, arrowLinePaint)

        // Tail hollow circle (wind origin)
        val tailFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDark) Color.parseColor("#0F172A") else Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(tailX, tailY, 5.2f, tailFillPaint)
        canvas.drawCircle(tailX, tailY, 5.2f, arrowLinePaint)

        // Arrowhead triangle (wind destination)
        val headLen = 13f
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

        // 3. Cardinal letters (B = Bắc, Đ = Đông, N = Nam, T = Tây)
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = cardinalColor
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val fm = labelPaint.fontMetrics
        val textHalfH = (fm.descent - fm.ascent) / 2f - fm.descent
        val labelR = outerR - 21f
        canvas.drawText("B", cx, cy - labelR + textHalfH, labelPaint)
        canvas.drawText("N", cx, cy + labelR + textHalfH, labelPaint)
        canvas.drawText("Đ", cx + labelR, cy + textHalfH, labelPaint)
        canvas.drawText("T", cx - labelR, cy + textHalfH, labelPaint)

        // 4. Center wind speed badge
        val centerR = sizePx * 0.21f
        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = centerBgColor
            style = Paint.Style.FILL
        }
        val discStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = centerStrokeColor
            strokeWidth = 1.6f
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
            textSize = 21f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(speedText, cx, cy + 2f, speedPaint)

        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textSecondary
            textSize = 11.5f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("km/h", cx, cy + 16f, unitPaint)

        return bmp
    }
}
