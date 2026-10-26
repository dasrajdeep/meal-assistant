package com.fiber.mymeals.data.remote

import com.fiber.mymeals.BuildConfig
import com.fiber.mymeals.data.model.GroceryItem
import com.fiber.mymeals.data.model.PlannedMeal
import com.fiber.mymeals.data.model.UserProfile
import com.fiber.mymeals.data.model.WeeklyPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
data class BackendTokenRequest(
    @SerialName("id_token")
    val idToken: String
)

@Serializable
data class BackendUserResponse(
    val id: Int,
    val email: String,
    @SerialName("display_name")
    val displayName: String,
    @SerialName("photo_url")
    val photoUrl: String? = null
)

@Serializable
data class BackendPreferencesDto(
    @SerialName("primary_goal")
    val primaryGoal: String = "Low Sugar Diet",
    @SerialName("native_cuisine")
    val nativeCuisine: String = "",
    @SerialName("staple_foods")
    val stapleFoods: String = "",
    @SerialName("breakfast_preferences")
    val breakfastPreferences: String = "",
    @SerialName("typical_ingredients")
    val typicalIngredients: String = "",
    @SerialName("preferred_recipe_sources")
    val preferredRecipeSources: String = "",
    @SerialName("custom_notes")
    val customNotes: String = "",
    @SerialName("daily_calories")
    val dailyCalories: Int? = 2200
)

@Serializable
data class BackendMealDto(
    val id: Long? = null,
    @SerialName("day_of_week")
    val dayOfWeek: Int,
    @SerialName("meal_type")
    val mealType: String,
    val title: String,
    val description: String = "",
    val ingredients: List<String> = emptyList(),
    val instructions: List<String> = emptyList(),
    @SerialName("prep_time_minutes")
    val prepTimeMinutes: Int? = null,
    @SerialName("cook_time_minutes")
    val cookTimeMinutes: Int? = null,
    val servings: Int? = 1,
    @SerialName("estimated_calories")
    val estimatedCalories: Int? = null,
    @SerialName("estimated_sugar_grams")
    val estimatedSugarGrams: Float? = null,
    @SerialName("estimated_protein_grams")
    val estimatedProteinGrams: Float? = null,
    @SerialName("estimated_carbs_grams")
    val estimatedCarbsGrams: Float? = null,
    @SerialName("estimated_fat_grams")
    val estimatedFatGrams: Float? = null,
    val rationale: String = "",
    @SerialName("source_url")
    val sourceUrl: String? = null,
    @SerialName("is_completed")
    val isCompleted: Boolean = false,
    @SerialName("adjustment_feedback")
    val adjustmentFeedback: String? = null
)

@Serializable
data class BackendGroceryDto(
    val id: Long? = null,
    val name: String,
    val quantity: String = "",
    val category: String = "Pantry",
    @SerialName("is_purchased")
    val isPurchased: Boolean = false
)

@Serializable
data class BackendWeeklyPlanDto(
    val id: Long? = null,
    @SerialName("week_start_date")
    val weekStartDate: Long,
    val summary: String = "",
    @SerialName("is_active")
    val isActive: Boolean = true,
    val meals: List<BackendMealDto> = emptyList(),
    val groceries: List<BackendGroceryDto> = emptyList()
)

@Serializable
data class BackendPlanGenerationRequest(
    @SerialName("force_regenerate")
    val forceRegenerate: Boolean = false
)

@Serializable
data class BackendMealFeedbackRequest(val feedback: String)

@Serializable
data class BackendMealCompletionRequest(
    @SerialName("is_completed") val isCompleted: Boolean,
    @SerialName("adjustment_feedback") val adjustmentFeedback: String? = null
)

@Serializable
data class BackendAllergyEvent(
    @SerialName("meal_title") val mealTitle: String,
    val ingredients: List<String> = emptyList(),
    val adjustments: String? = null,
    val symptoms: List<String> = emptyList(),
    @SerialName("digestion_status") val digestionStatus: String = "Normal",
    @SerialName("blood_sugar_status") val bloodSugarStatus: String? = null,
    val notes: String = ""
)

@Serializable
data class BackendAllergyAnalysisRequest(val events: List<BackendAllergyEvent>)

@Serializable
data class BackendAllergyMutation(
    val allergen: String? = null,
    val severity: String? = null,
    @SerialName("detected_reason") val detectedReason: String? = null,
    @SerialName("is_active") val isActive: Boolean? = null
)

@Serializable
data class BackendAllergyDto(
    val id: Long,
    val allergen: String,
    val severity: String = "SUSPECTED",
    @SerialName("detected_reason") val detectedReason: String = "",
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("detected_timestamp") val detectedTimestamp: Long = 0
)

@Serializable
data class BackendGroceryMutation(
    val name: String,
    val category: String = "Pantry",
    val quantity: String? = null,
    @SerialName("is_purchased") val isPurchased: Boolean? = null
)

@Serializable
data class BackendMealLogMutation(
    val title: String,
    val description: String = "",
    val source: String = "COOKED",
    @SerialName("restaurant_name") val restaurantName: String? = null,
    val ingredients: List<String> = emptyList(),
    val adjustments: String? = null,
    val calories: Int? = null,
    @SerialName("sugar_grams") val sugarGrams: Float? = null
)

@Serializable
data class BackendHealthLogMutation(
    @SerialName("meal_title") val mealTitle: String? = null,
    @SerialName("energy_level") val energyLevel: Int = 3,
    @SerialName("digestion_status") val digestionStatus: String = "Normal",
    @SerialName("blood_sugar_status") val bloodSugarStatus: String? = null,
    @SerialName("blood_sugar_value") val bloodSugarValue: Float? = null,
    val weight: Float? = null,
    val symptoms: List<String> = emptyList(),
    @SerialName("feedback_notes") val feedbackNotes: String = ""
)

@Serializable
data class BackendCreatedRecord(val id: Long)

class BackendApiService(
    private val configuredUrl: String = BuildConfig.BACKEND_BASE_URL
) {
    // List of candidate endpoints for emulator (10.0.2.2), adb reverse (localhost), and LAN Wi-Fi IP (10.0.0.5)
    private val baseUrls = listOf(
        configuredUrl,
        "http://localhost:8001",
        "http://127.0.0.1:8001",
        "http://10.0.0.5:8001",
        "http://10.0.2.2:8001"
    ).distinct()

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private suspend fun <T> tryAllUrls(action: (baseUrl: String) -> T?): T? {
        for (url in baseUrls) {
            try {
                val result = action(url)
                if (result != null) return result
            } catch (_: Exception) {}
        }
        return null
    }

    suspend fun verifyToken(idToken: String): BackendUserResponse? = withContext(Dispatchers.IO) {
        val payload = BackendTokenRequest(idToken = idToken)
        val body = json.encodeToString(payload).toRequestBody("application/json".toMediaType())

        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/auth/verify")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val str = resp.body?.string() ?: return@use null
                json.decodeFromString<BackendUserResponse>(str)
            }
        }
    }

    suspend fun syncPreferences(idToken: String, profile: UserProfile): Boolean = withContext(Dispatchers.IO) {
        val payload = BackendPreferencesDto(
            primaryGoal = profile.primaryGoal,
            nativeCuisine = profile.nativeCuisine,
            stapleFoods = profile.stapleFoods,
            breakfastPreferences = profile.breakfastPreferences,
            typicalIngredients = profile.typicalIngredients,
            preferredRecipeSources = profile.preferredRecipeSources,
            customNotes = profile.customNotes,
            dailyCalories = profile.dailyCalorieTarget
        )
        val body = json.encodeToString(payload).toRequestBody("application/json".toMediaType())

        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/user/preferences")
                .header("Authorization", "Bearer $idToken")
                .put(body)
                .build()
            client.newCall(req).execute().use { if (it.isSuccessful) true else null }
        } ?: false
    }

    suspend fun fetchPreferences(idToken: String): BackendPreferencesDto? = withContext(Dispatchers.IO) {
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/user/preferences")
                .header("Authorization", "Bearer $idToken")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val str = resp.body?.string() ?: return@use null
                json.decodeFromString<BackendPreferencesDto>(str)
            }
        }
    }

    suspend fun fetchCurrentPlan(idToken: String): BackendWeeklyPlanDto? = withContext(Dispatchers.IO) {
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/plans/current")
                .header("Authorization", "Bearer $idToken")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val str = resp.body?.string() ?: return@use null
                json.decodeFromString<BackendWeeklyPlanDto>(str)
            }
        }
    }

    suspend fun generateCurrentPlan(
        idToken: String,
        forceRegenerate: Boolean
    ): BackendWeeklyPlanDto? = withContext(Dispatchers.IO) {
        val payload = BackendPlanGenerationRequest(forceRegenerate)
        val body = json.encodeToString(payload).toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/plans/generate")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val str = resp.body?.string() ?: return@use null
                json.decodeFromString<BackendWeeklyPlanDto>(str)
            }
        }
    }

    suspend fun customizeMeal(
        idToken: String,
        dayOfWeek: Int,
        mealType: String,
        feedback: String
    ): BackendMealDto? = withContext(Dispatchers.IO) {
        val body = json.encodeToString(BackendMealFeedbackRequest(feedback))
            .toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/plans/current/meals/$dayOfWeek/${mealType.lowercase()}/customize")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val responseBody = resp.body?.string() ?: return@use null
                json.decodeFromString<BackendMealDto>(responseBody)
            }
        }
    }

    suspend fun completePlannedMeal(
        idToken: String,
        dayOfWeek: Int,
        mealType: String,
        isCompleted: Boolean,
        adjustmentFeedback: String?
    ): Boolean = withContext(Dispatchers.IO) {
        val payload = BackendMealCompletionRequest(isCompleted, adjustmentFeedback)
        val body = json.encodeToString(payload).toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/plans/current/meals/$dayOfWeek/${mealType.lowercase()}/complete")
                .header("Authorization", "Bearer $idToken")
                .put(body)
                .build()
            client.newCall(req).execute().use { if (it.isSuccessful) true else null }
        } ?: false
    }

    suspend fun analyzeAllergyFeedback(
        idToken: String,
        events: List<BackendAllergyEvent>
    ): List<BackendAllergyDto>? = withContext(Dispatchers.IO) {
        val body = json.encodeToString(BackendAllergyAnalysisRequest(events))
            .toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/allergies/analyze")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val responseBody = resp.body?.string() ?: return@use null
                json.decodeFromString<List<BackendAllergyDto>>(responseBody)
            }
        }
    }

    suspend fun createAllergy(
        idToken: String,
        allergen: String,
        severity: String,
        reason: String
    ): BackendAllergyDto? = withContext(Dispatchers.IO) {
        val payload = BackendAllergyMutation(allergen = allergen, severity = severity, detectedReason = reason, isActive = true)
        val body = json.encodeToString(payload).toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/allergies")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val responseBody = resp.body?.string() ?: return@use null
                json.decodeFromString<BackendAllergyDto>(responseBody)
            }
        }
    }

    suspend fun updateAllergy(
        idToken: String,
        allergen: String,
        severity: String? = null,
        isActive: Boolean? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val payload = BackendAllergyMutation(severity = severity, isActive = isActive)
        val body = json.encodeToString(payload).toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/allergies/by-name/${java.net.URLEncoder.encode(allergen, "UTF-8")}")
                .header("Authorization", "Bearer $idToken")
                .patch(body)
                .build()
            client.newCall(req).execute().use { if (it.isSuccessful) true else null }
        } ?: false
    }

    suspend fun updateCurrentGrocery(
        idToken: String,
        item: BackendGroceryMutation
    ): Boolean = withContext(Dispatchers.IO) {
        val body = json.encodeToString(item).toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/plans/current/groceries")
                .header("Authorization", "Bearer $idToken")
                .patch(body)
                .build()
            client.newCall(req).execute().use { if (it.isSuccessful) true else null }
        } ?: false
    }

    suspend fun addCurrentGrocery(
        idToken: String,
        name: String,
        category: String,
        quantity: String = ""
    ): BackendGroceryDto? = withContext(Dispatchers.IO) {
        val payload = BackendGroceryMutation(name = name, category = category, quantity = quantity)
        val body = json.encodeToString(payload).toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/plans/current/groceries")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val responseBody = resp.body?.string() ?: return@use null
                json.decodeFromString<BackendGroceryDto>(responseBody)
            }
        }
    }

    suspend fun createMealLog(idToken: String, meal: BackendMealLogMutation): Boolean = withContext(Dispatchers.IO) {
        val body = json.encodeToString(meal).toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/meal-logs")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { if (it.isSuccessful) true else null }
        } ?: false
    }

    suspend fun createHealthLog(idToken: String, health: BackendHealthLogMutation): Boolean = withContext(Dispatchers.IO) {
        val body = json.encodeToString(health).toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/health-logs")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { if (it.isSuccessful) true else null }
        } ?: false
    }

    suspend fun syncWeeklyPlan(
        idToken: String,
        plan: WeeklyPlan,
        meals: List<PlannedMeal>,
        groceries: List<GroceryItem>
    ): Boolean = withContext(Dispatchers.IO) {
        val payload = BackendWeeklyPlanDto(
            weekStartDate = plan.weekStartDate,
            summary = plan.summary,
            isActive = plan.isActive,
            meals = meals.map {
                BackendMealDto(
                    dayOfWeek = it.dayOfWeek,
                    mealType = it.mealType.name,
                    title = it.title,
                    description = it.description,
                    ingredients = it.ingredients,
                    instructions = it.instructions,
                    prepTimeMinutes = it.prepTimeMinutes,
                    cookTimeMinutes = it.cookTimeMinutes,
                    servings = it.servings,
                    estimatedCalories = it.estimatedCalories,
                    estimatedSugarGrams = it.estimatedSugarGrams,
                    estimatedProteinGrams = it.estimatedProteinGrams,
                    estimatedCarbsGrams = it.estimatedCarbsGrams,
                    estimatedFatGrams = it.estimatedFatGrams,
                    rationale = it.rationale,
                    sourceUrl = it.sourceUrl,
                    isCompleted = it.isCompleted,
                    adjustmentFeedback = it.adjustmentFeedback
                )
            },
            groceries = groceries.map {
                BackendGroceryDto(
                    name = it.name,
                    quantity = it.quantity,
                    category = it.category,
                    isPurchased = it.isPurchased
                )
            }
        )

        val body = json.encodeToString(payload).toRequestBody("application/json".toMediaType())

        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/plans")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { if (it.isSuccessful) true else null }
        } ?: false
    }
}
