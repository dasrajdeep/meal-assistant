package com.fiber.mymeals

import com.fiber.mymeals.util.DateUtils
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class DateUtilsTest {

    @Test
    fun testPlanDayOffsetForToday() {
        val saturday = Calendar.getInstance().apply {
            clear()
            set(2026, Calendar.OCTOBER, 24, 0, 0, 0)
        }.timeInMillis
        val tuesdayAfternoon = Calendar.getInstance().apply {
            clear()
            set(2026, Calendar.OCTOBER, 27, 15, 30, 0)
        }.timeInMillis
        assertEquals(0, DateUtils.getPlanDayOffsetForToday(saturday, saturday))
        assertEquals(3, DateUtils.getPlanDayOffsetForToday(saturday, tuesdayAfternoon))
        val tuesdayMidnight = Calendar.getInstance().apply {
            clear()
            set(2026, Calendar.OCTOBER, 27, 0, 0, 0)
        }.timeInMillis
        assertEquals(-3, DateUtils.getPlanDayOffsetForToday(tuesdayMidnight, saturday))
    }

    @Test
    fun testServerUtcMidnightWeekStartKeepsTodayEditableInWesternTimezones() {
        val original = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles"))
            val utcSaturday = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(2026, Calendar.OCTOBER, 31, 0, 0, 0)
            }.timeInMillis
            val saturdayEvening = Calendar.getInstance().apply {
                clear()
                set(2026, Calendar.OCTOBER, 31, 17, 49, 0)
            }.timeInMillis
            assertEquals(0, DateUtils.getPlanDayOffsetForToday(utcSaturday, saturdayEvening))
        } finally {
            java.util.TimeZone.setDefault(original)
        }
    }

    @Test
    fun testSaturdayStartOfWeek() {
        // Sunday: 2025-05-18 12:00:00
        val cal = Calendar.getInstance().apply {
            set(2025, Calendar.MAY, 18, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val sundayMillis = cal.timeInMillis

        val saturdayStart = DateUtils.getStartOfCurrentWeekSaturday(sundayMillis)

        val satCal = Calendar.getInstance().apply { timeInMillis = saturdayStart }
        assertEquals(Calendar.SATURDAY, satCal.get(Calendar.DAY_OF_WEEK))
        assertEquals(17, satCal.get(Calendar.DAY_OF_MONTH))
        assertEquals(0, satCal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, satCal.get(Calendar.MINUTE))
        assertEquals(0, satCal.get(Calendar.SECOND))
    }

    @Test
    fun testSaturdayItselfIsStart() {
        // Saturday: 2025-05-17 15:30:00
        val cal = Calendar.getInstance().apply {
            set(2025, Calendar.MAY, 17, 15, 30, 0)
        }
        val satMillis = cal.timeInMillis

        val start = DateUtils.getStartOfCurrentWeekSaturday(satMillis)
        val satCal = Calendar.getInstance().apply { timeInMillis = start }
        assertEquals(Calendar.SATURDAY, satCal.get(Calendar.DAY_OF_WEEK))
        assertEquals(17, satCal.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun testFridayEndOfWeekOffset() {
        // Friday: 2025-05-23
        val cal = Calendar.getInstance().apply {
            set(2025, Calendar.MAY, 23, 10, 0, 0)
        }
        val fridayMillis = cal.timeInMillis

        val dayOffset = DateUtils.getCurrentDayOffsetFromSaturday(fridayMillis)
        assertEquals(6, dayOffset) // Day 6 is Friday
        assertEquals("Friday", DateUtils.getDayLabel(dayOffset))
    }
}
