package com.thaitrungtin.docthongbao.core

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class CalendarHighlight(
    val header: String,
    val title: String,
    val isToday: Boolean,
    val daysUntil: Int
)

data class UserCalendarEvent(
    val title: String,
    val beginMs: Long,
    val allDay: Boolean,
    val daysUntil: Int
)

/**
 * Pure-Kotlin Vietnamese Solar & Lunar Holiday + Mùng 1 / Rằm (15 ÂL) + user event merger.
 * 100% offline & JVM unit-testable.
 */
object CalendarEventLookup {

    fun holidayNameForDate(day: Int, month: Int, year: Int): String? {
        val lunar = VietnameseLunarCalendar.solarToLunar(day, month, year)

        // 1. Major Lunar Holidays (excluding leap month duplicates except Mùng 1 / Rằm)
        if (!lunar.isLeapMonth) {
            when {
                lunar.month == 1 && lunar.day == 1 -> return "Tết Nguyên Đán (Mùng 1)"
                lunar.month == 1 && lunar.day == 2 -> return "Mùng 2 Tết Nguyên Đán"
                lunar.month == 1 && lunar.day == 3 -> return "Mùng 3 Tết Nguyên Đán"
                lunar.month == 1 && lunar.day == 15 -> return "Rằm tháng Giêng"
                lunar.month == 3 && lunar.day == 3 -> return "Tết Hàn Thực (3/3 ÂL)"
                lunar.month == 3 && lunar.day == 10 -> return "Giỗ Tổ Hùng Vương"
                lunar.month == 4 && lunar.day == 15 -> return "Lễ Phật Đản"
                lunar.month == 5 && lunar.day == 5 -> return "Tết Đoan Ngọ"
                lunar.month == 7 && lunar.day == 15 -> return "Lễ Vu Lan (Rằm 7)"
                lunar.month == 8 && lunar.day == 15 -> return "Tết Trung Thu"
                lunar.month == 12 && lunar.day == 23 -> return "Ông Công Ông Táo"
            }

            // Detect Tất Niên / Giao Thừa (last day of 12th lunar month: tomorrow is 1/1 ÂL!)
            if (lunar.month == 12 && lunar.day >= 29) {
                val nextCal = Calendar.getInstance().apply {
                    clear()
                    set(year, month - 1, day)
                    add(Calendar.DAY_OF_MONTH, 1)
                }
                val tomorrowLunar = VietnameseLunarCalendar.solarToLunar(
                    nextCal.get(Calendar.DAY_OF_MONTH),
                    nextCal.get(Calendar.MONTH) + 1,
                    nextCal.get(Calendar.YEAR)
                )
                if (tomorrowLunar.month == 1 && tomorrowLunar.day == 1) {
                    return "Giao thừa · Tất niên"
                }
            }
        }

        // 2. Major Solar Holidays
        when {
            month == 1 && day == 1 -> return "Tết Dương lịch"
            month == 2 && day == 14 -> return "Lễ Tình nhân 14/2"
            month == 3 && day == 8 -> return "Quốc tế Phụ nữ 8/3"
            month == 4 && day == 30 -> return "Giải phóng miền Nam 30/4"
            month == 5 && day == 1 -> return "Quốc tế Lao động 1/5"
            month == 6 && day == 1 -> return "Quốc tế Thiếu nhi 1/6"
            month == 7 && day == 27 -> return "Thương binh Liệt sĩ 27/7"
            month == 9 && day == 2 -> return "Quốc khánh 2/9"
            month == 10 && day == 20 -> return "Phụ nữ Việt Nam 20/10"
            month == 11 && day == 20 -> return "Nhà giáo Việt Nam 20/11"
            month == 12 && day == 24 -> return "Đêm Giáng sinh"
            month == 12 && day == 25 -> return "Lễ Giáng sinh"
            month == 12 && day == 31 -> return "Giao thừa Dương lịch"
        }

        // 3. Monthly Mùng 1 & Rằm (15 Âm lịch)
        if (lunar.day == 1) {
            return if (lunar.isLeapMonth) "Mùng 1/${lunar.month} nhuận" else "Mùng 1/${lunar.month} Âm lịch"
        }
        if (lunar.day == 15) {
            return if (lunar.isLeapMonth) "Rằm tháng ${lunar.month} nhuận" else "Ngày Rằm (15/${lunar.month})"
        }

        return null
    }

    /**
     * Resolves the best highlight to display on the flipping second face of the Widget's Date area:
     * Priority:
     *  1) Today's personal Calendar event / birthday
     *  2) Today's Vietnamese Solar/Lunar Holiday or Mùng 1 / Rằm
     *  3) Nearest upcoming event/birthday OR holiday/Mùng 1/Rằm (always returns a live countdown!)
     */
    fun resolveHighlight(
        todayDay: Int,
        todayMonth: Int,
        todayYear: Int,
        userEvents: List<UserCalendarEvent> = emptyList(),
        timeFormatter: (Long) -> String = { ms ->
            SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))
        }
    ): CalendarHighlight {
        // 1. User's personal Calendar event / birthday TODAY
        val todayUser = userEvents.firstOrNull { it.daysUntil == 0 && it.title.isNotBlank() }
        if (todayUser != null) {
            val header = if (todayUser.allDay) {
                "Hôm nay · Sự kiện"
            } else {
                "Hôm nay · ${timeFormatter(todayUser.beginMs)}"
            }
            return CalendarHighlight(
                header = header,
                title = todayUser.title,
                isToday = true,
                daysUntil = 0
            )
        }

        // 2. Today's Holiday / Mùng 1 / Rằm
        holidayNameForDate(todayDay, todayMonth, todayYear)?.let { holiday ->
            return CalendarHighlight(
                header = "Hôm nay · Kỷ niệm",
                title = holiday,
                isToday = true,
                daysUntil = 0
            )
        }

        // 3. Compare nearest upcoming User Event vs nearest upcoming Holiday / Mùng 1 / Rằm
        val nextUser = userEvents
            .filter { it.daysUntil in 1..45 && it.title.isNotBlank() }
            .minByOrNull { it.daysUntil }

        val nextHoliday = findNextHoliday(todayDay, todayMonth, todayYear, maxDaysAhead = 45)

        val chosenIsUser = when {
            nextUser != null && nextHoliday != null -> nextUser.daysUntil <= nextHoliday.first
            nextUser != null -> true
            else -> false
        }

        if (chosenIsUser && nextUser != null) {
            val header = if (nextUser.daysUntil == 1) "Ngày mai · Lịch" else "Còn ${nextUser.daysUntil} ngày"
            return CalendarHighlight(
                header = header,
                title = nextUser.title,
                isToday = false,
                daysUntil = nextUser.daysUntil
            )
        }

        if (nextHoliday != null) {
            val (days, name) = nextHoliday
            val header = if (days == 1) "Ngày mai" else "Còn $days ngày"
            return CalendarHighlight(
                header = header,
                title = name,
                isToday = false,
                daysUntil = days
            )
        }

        return CalendarHighlight(
            header = "Lịch hôm nay",
            title = "Không có sự kiện",
            isToday = false,
            daysUntil = 0
        )
    }

    private fun findNextHoliday(
        startDay: Int,
        startMonth: Int,
        startYear: Int,
        maxDaysAhead: Int
    ): Pair<Int, String>? {
        val cal = Calendar.getInstance().apply {
            clear()
            set(startYear, startMonth - 1, startDay)
        }
        for (offset in 1..maxDaysAhead) {
            cal.add(Calendar.DAY_OF_MONTH, 1)
            val name = holidayNameForDate(
                cal.get(Calendar.DAY_OF_MONTH),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.YEAR)
            )
            if (name != null) return offset to name
        }
        return null
    }
}

/**
 * Safely reads today's and upcoming 30-day birthdays/events from Android CalendarContract
 * when READ_CALENDAR permission is granted. Zero crash & graceful fallback when not granted.
 */
object DeviceCalendarReader {

    fun hasCalendarPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun readTodayHighlight(context: Context, now: Calendar = Calendar.getInstance()): CalendarHighlight {
        val userEvents = if (hasCalendarPermission(context)) {
            queryUpcomingEvents(context, now, daysAhead = 30)
        } else {
            emptyList()
        }
        return CalendarEventLookup.resolveHighlight(
            todayDay = now.get(Calendar.DAY_OF_MONTH),
            todayMonth = now.get(Calendar.MONTH) + 1,
            todayYear = now.get(Calendar.YEAR),
            userEvents = userEvents
        )
    }

    private fun queryUpcomingEvents(
        context: Context,
        now: Calendar,
        daysAhead: Int
    ): List<UserCalendarEvent> {
        val startOfToday = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startMs = startOfToday.timeInMillis
        val endMs = startMs + (daysAhead + 1L) * 24L * 60L * 60L * 1000L

        val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uriBuilder, startMs)
        ContentUris.appendId(uriBuilder, endMs)

        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY
        )

        val results = ArrayList<UserCalendarEvent>()
        runCatching {
            context.contentResolver.query(
                uriBuilder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cursor ->
                val idxTitle = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val idxBegin = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val idxEnd = cursor.getColumnIndex(CalendarContract.Instances.END)
                val idxAllDay = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                val nowMs = now.timeInMillis

                while (cursor.moveToNext() && results.size < 20) {
                    val title = if (idxTitle >= 0) cursor.getString(idxTitle)?.trim().orEmpty() else ""
                    if (title.isEmpty()) continue
                    val begin = if (idxBegin >= 0) cursor.getLong(idxBegin) else 0L
                    val end = if (idxEnd >= 0) cursor.getLong(idxEnd) else begin
                    val allDay = idxAllDay >= 0 && cursor.getInt(idxAllDay) != 0

                    // Skip non-all-day events that already finished earlier today
                    if (!allDay && end > 0L && end < nowMs) continue

                    val daysUntil = computeCalendarDayOffset(startOfToday, begin, allDay)
                    if (daysUntil < 0) continue

                    results.add(
                        UserCalendarEvent(
                            title = title,
                            beginMs = begin,
                            allDay = allDay,
                            daysUntil = daysUntil
                        )
                    )
                }
            }
        }
        return results
    }

    private fun computeCalendarDayOffset(startOfToday: Calendar, eventBeginMs: Long, allDay: Boolean): Int {
        // Android stores ALL_DAY event timestamps in UTC midnight; convert safely to local calendar day.
        val cal = if (allDay) {
            Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = eventBeginMs }
        } else {
            Calendar.getInstance().apply { timeInMillis = eventBeginMs }
        }
        val eventLocalDay = Calendar.getInstance().apply {
            clear()
            set(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
        }
        val todayLocalDay = Calendar.getInstance().apply {
            clear()
            set(
                startOfToday.get(Calendar.YEAR),
                startOfToday.get(Calendar.MONTH),
                startOfToday.get(Calendar.DAY_OF_MONTH)
            )
        }
        val diffMs = eventLocalDay.timeInMillis - todayLocalDay.timeInMillis
        return (diffMs / (24L * 60L * 60L * 1000L)).toInt()
    }
}
