package com.fiber.mymeals

import org.junit.Assert.assertEquals
import org.junit.Test

class DayMappingTest {

    @Test
    fun testDayNameFallbackMapping() {
        val days = listOf("Saturday", "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday")
        val expected = listOf(0, 1, 2, 3, 4, 5, 6)

        for (i in days.indices) {
            val name = days[i]
            val resolvedOffset = when {
                name.contains("sat", ignoreCase = true) -> 0
                name.contains("sun", ignoreCase = true) -> 1
                name.contains("mon", ignoreCase = true) -> 2
                name.contains("tue", ignoreCase = true) -> 3
                name.contains("wed", ignoreCase = true) -> 4
                name.contains("thu", ignoreCase = true) -> 5
                name.contains("fri", ignoreCase = true) -> 6
                else -> -1
            }
            assertEquals(expected[i], resolvedOffset)
        }
    }
}
