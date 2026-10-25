package com.fiber.mymeals

import com.fiber.mymeals.util.DateUtils
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class DateUtilsTest {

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
