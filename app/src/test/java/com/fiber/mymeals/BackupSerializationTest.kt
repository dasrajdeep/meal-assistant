package com.fiber.mymeals

import com.fiber.mymeals.data.drive.FullBackupData
import com.fiber.mymeals.data.model.*
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class BackupSerializationTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
    }

    @Test
    fun testSerializationAndDeserialization() {
        val backup = FullBackupData(
            profile = UserProfile(
                displayName = "Test User",
                primaryGoal = "Low Sugar Diet",
                nativeCuisine = "South Indian",
                stapleFoods = "Rice, Lentils, Oats",
                breakfastPreferences = "Savory warm breakfast",
                typicalIngredients = "Mustard seeds, Curry leaves, Ghee"
            ),
            weeklyPlans = listOf(
                WeeklyPlan(id = 1, weekStartDate = 1000L, summary = "Week 1")
            ),
            plannedMeals = listOf(
                PlannedMeal(
                    id = 1,
                    weeklyPlanId = 1,
                    dayOfWeek = 0,
                    mealType = MealType.BREAKFAST,
                    title = "Avocado Toast with Eggs",
                    description = "Whole grain toast with avocado and eggs",
                    ingredients = listOf("Avocado", "Eggs", "Toast"),
                    isCompleted = true,
                    adjustmentFeedback = "Swapped for sourdough toast"
                )
            ),
            groceryItems = listOf(
                GroceryItem(id = 1, weeklyPlanId = 1, name = "Eggs", quantity = "1 dozen", category = "Produce")
            ),
            mealRecords = listOf(
                MealRecord(id = 1, title = "Pad Thai", source = MealSource.EATEN_OUT, restaurantName = "Thai Palace")
            ),
            healthLogs = listOf(
                HealthLog(id = 1, mealRecordId = 1, energyLevel = 4, digestionStatus = "Bloated", symptoms = listOf("Bloating"))
            ),
            allergies = listOf(
                AllergyIntoleranceRecord(id = 1, allergen = "Peanuts", severity = "CONFIRMED")
            )
        )

        val serialized = json.encodeToString(backup)
        assertNotNull(serialized)

        val deserialized = json.decodeFromString<FullBackupData>(serialized)
        assertEquals("Test User", deserialized.profile?.displayName)
        assertEquals("South Indian", deserialized.profile?.nativeCuisine)
        assertEquals("Rice, Lentils, Oats", deserialized.profile?.stapleFoods)
        assertEquals(1, deserialized.weeklyPlans.size)
        assertEquals("Avocado Toast with Eggs", deserialized.plannedMeals.first().title)
        assertEquals("Swapped for sourdough toast", deserialized.plannedMeals.first().adjustmentFeedback)
        assertEquals("Thai Palace", deserialized.mealRecords.first().restaurantName)
        assertEquals("Bloated", deserialized.healthLogs.first().digestionStatus)
        assertEquals("Peanuts", deserialized.allergies.first().allergen)
    }
}
