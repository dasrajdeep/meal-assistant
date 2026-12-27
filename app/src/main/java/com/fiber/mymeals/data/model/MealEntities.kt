package com.fiber.mymeals.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class MealType {
    BREAKFAST, LUNCH, DINNER, SNACK
}

enum class MealSource {
    PLANNED, COOKED, EATEN_OUT
}

@Serializable
@Entity(tableName = "weekly_plans")
data class WeeklyPlan(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val weekStartDate: Long, // Epoch timestamp of the Saturday starting the week (00:00:00)
    val summary: String,
    val isActive: Boolean = true,
    val stage: String = "PLANNED", // GROCERIES = list built, meals not planned yet
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "planned_meals")
data class PlannedMeal(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val weeklyPlanId: Long,
    val dayOfWeek: Int, // 0 = Saturday, 1 = Sunday, ..., 6 = Friday
    val mealType: MealType,
    val title: String,
    val description: String,
    val ingredients: List<String> = emptyList(),
    val instructions: List<String> = emptyList(),
    val prepTimeMinutes: Int? = null,
    val cookTimeMinutes: Int? = null,
    val servings: Int? = 1,
    val estimatedCalories: Int? = null,
    val estimatedSugarGrams: Float? = null,
    val estimatedProteinGrams: Float? = null,
    val estimatedCarbsGrams: Float? = null,
    val estimatedFatGrams: Float? = null,
    val rationale: String = "",
    val isCompleted: Boolean = false,
    val adjustmentFeedback: String? = null,
    val completedTimestamp: Long? = null
)

@Serializable
@Entity(tableName = "grocery_items")
data class GroceryItem(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val weeklyPlanId: Long,
    val name: String,
    val quantity: String = "",
    val category: String = "Pantry", // Produce, Meats/Proteins, Dairy & Substitutes, Pantry, etc.
    val isPurchased: Boolean = false,
    val serverId: Long? = null,
    val isManual: Boolean = false
)

@Serializable
@Entity(tableName = "meal_records")
data class MealRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val description: String = "",
    val source: MealSource = MealSource.COOKED,
    val restaurantName: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val ingredients: List<String> = emptyList(),
    val adjustments: String? = null,
    val calories: Int? = null,
    val sugarGrams: Float? = null,
    val mealType: String? = null
)

@Serializable
@Entity(tableName = "health_logs")
data class HealthLog(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val mealRecordId: Long? = null,
    val mealTitle: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val energyLevel: Int = 3, // 1 to 5
    val digestionStatus: String = "Normal", // Normal, Great, Bloated, Cramps, Acid Reflux, Heavy
    val bloodSugarStatus: String? = null, // Stable, Mild Spike, High Spike, Crash
    val bloodSugarValue: Float? = null, // mg/dL
    val weight: Float? = null, // kg or lbs
    val symptoms: List<String> = emptyList(), // "Bloating", "Sugar Crash", "Acid Reflux", "Fatigue"
    val feedbackNotes: String = ""
)

@Serializable
@Entity(tableName = "allergies_intolerances")
data class AllergyIntoleranceRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val allergen: String,
    val severity: String = "SUSPECTED", // SUSPECTED, CONFIRMED
    val detectedReason: String = "",
    val isActive: Boolean = true,
    val detectedTimestamp: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "user_profile")
data class UserProfile(
    @PrimaryKey
    val id: Int = 1,
    val displayName: String = "User",
    val email: String = "",
    val photoUrl: String? = null,
    val lastIdToken: String? = null,
    val primaryGoal: String = "Low Sugar Diet", // e.g. "Gain Weight", "Low Sugar Diet", "Muscle Building", "Weight Loss"
    val nativeCuisine: String = "", // e.g. South Indian, Mediterranean, Mexican, East Asian, American
    val stapleFoods: String = "", // e.g. Rice, Lentils, Oats, Sourdough, Quinoa, Tofu
    val breakfastPreferences: String = "", // e.g. Savory warm breakfasts, Smoothies, Eggs & Greens, Light coffee & fruit
    val typicalIngredients: String = "", // e.g. Olive oil, Garlic, Ginger, Turmeric, Ghee, Avocado, Black beans
    val preferredRecipeSources: String = "", // e.g. allrecipes.com, seriousEats.com, nytcooking.com, minimalistbaker.com
    val customNotes: String = "",
    val dailyCalorieTarget: Int? = 2200,
    val venueSearchArea: String = "",
    val maxGroceryItems: Int? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

class Converters {
    private val json = Json { ignoreUnknownKeys = true }

    @TypeConverter
    fun fromStringList(value: List<String>?): String {
        return json.encodeToString(value ?: emptyList())
    }

    @TypeConverter
    fun toStringList(value: String?): List<String> {
        if (value.isNullOrEmpty()) return emptyList()
        return try {
            json.decodeFromString(value)
        } catch (_: Exception) {
            emptyList()
        }
    }
}
