package com.fiber.mymeals.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object DateUtils {

    /**
     * Calculates the start timestamp (epoch millis at 00:00:00.000) of the current week's Saturday.
     * Weeks reset every Saturday.
     * If today is Saturday, today is the start of the week.
     * If today is Sunday through Friday, the preceding Saturday is the start of the week.
     */
    fun getStartOfCurrentWeekSaturday(nowMillis: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK) // Calendar.SUNDAY = 1, ..., Calendar.SATURDAY = 7
        val daysToSubtract = when (dayOfWeek) {
            Calendar.SATURDAY -> 0
            Calendar.SUNDAY -> 1
            Calendar.MONDAY -> 2
            Calendar.TUESDAY -> 3
            Calendar.WEDNESDAY -> 4
            Calendar.THURSDAY -> 5
            Calendar.FRIDAY -> 6
            else -> 0
        }

        cal.add(Calendar.DAY_OF_YEAR, -daysToSubtract)
        return cal.timeInMillis
    }

    /**
     * Given the week's Saturday start timestamp, returns the timestamp for day offset (0 = Saturday, 1 = Sunday, ..., 6 = Friday).
     */
    fun getTimestampForDayOffset(weekStartSaturday: Long, dayOffset: Int): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = weekStartSaturday
            add(Calendar.DAY_OF_YEAR, dayOffset)
        }
        return cal.timeInMillis
    }

    /**
     * Returns day index (0..6) relative to Saturday for current time.
     */
    fun getCurrentDayOffsetFromSaturday(nowMillis: Long = System.currentTimeMillis()): Int {
        val weekStart = getStartOfCurrentWeekSaturday(nowMillis)
        val diffDays = ((nowMillis - weekStart) / (1000L * 60 * 60 * 24)).toInt()
        return diffDays.coerceIn(0, 6)
    }

    /** Day index of today within a plan starting at [weekStartMillis]; negative if the plan is in the future. */
    fun getPlanDayOffsetForToday(weekStartMillis: Long, nowMillis: Long = System.currentTimeMillis()): Int {
        val startOfToday = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val dayMillis = 24L * 60 * 60 * 1000
        // Server-created plans start at UTC midnight, which is the previous evening locally, so round instead of using the local date.
        return Math.round((startOfToday - weekStartMillis).toDouble() / dayMillis).toInt()
    }

    fun getDayLabel(dayOffset: Int): String {
        return when (dayOffset) {
            0 -> "Saturday"
            1 -> "Sunday"
            2 -> "Monday"
            3 -> "Tuesday"
            4 -> "Wednesday"
            5 -> "Thursday"
            6 -> "Friday"
            else -> "Day $dayOffset"
        }
    }

    fun getShortDayLabel(dayOffset: Int): String {
        return when (dayOffset) {
            0 -> "Sat"
            1 -> "Sun"
            2 -> "Mon"
            3 -> "Tue"
            4 -> "Wed"
            5 -> "Thu"
            6 -> "Fri"
            else -> "D$dayOffset"
        }
    }

    fun formatDate(timestamp: Long): String {
        val sdf = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
        return sdf.format(Date(timestamp))
    }

    fun formatDateTime(timestamp: Long): String {
        val sdf = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
        return sdf.format(Date(timestamp))
    }
}
