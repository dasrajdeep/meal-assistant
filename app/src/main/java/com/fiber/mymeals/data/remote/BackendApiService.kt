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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    val dailyCalories: Int? = 2200,
    @SerialName("venue_search_area")
    val venueSearchArea: String = "",
    @SerialName("max_grocery_items")
    val maxGroceryItems: Int? = null,
    @SerialName("updated_at")
    val updatedAt: Long? = null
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
    val isPurchased: Boolean = false,
    @SerialName("is_manual")
    val isManual: Boolean = false
)

@Serializable
data class BackendInventoryBudgetDto(
    @SerialName("excluded_count") val excludedCount: Int,
    @SerialName("grocery_count") val groceryCount: Int,
    @SerialName("total_count") val totalCount: Int,
    val limit: Int?,
    val remaining: Int?
)

@Serializable
data class BackendWeeklyPlanDto(
    val id: Long? = null,
    @SerialName("week_start_date")
    val weekStartDate: Long,
    val summary: String = "",
    @SerialName("is_active")
    val isActive: Boolean = true,
    val stage: String = "PLANNED",
    val meals: List<BackendMealDto> = emptyList(),
    val groceries: List<BackendGroceryDto> = emptyList()
)

@Serializable
data class BackendPlanGenerationRequest(
    @SerialName("force_regenerate")
    val forceRegenerate: Boolean = false,
    @SerialName("week_start_date")
    val weekStartDate: Long? = null
)

@Serializable
data class BackendEatingOutRequest(val limit: Int = 5)

@Serializable
data class BackendEatingOutVenueDto(
    @SerialName("place_id") val placeId: String,
    val name: String,
    val address: String = "",
    @SerialName("venue_type") val venueType: String = "",
    @SerialName("google_maps_url") val googleMapsUrl: String = "",
    @SerialName("website_url") val websiteUrl: String = "",
    @SerialName("price_level") val priceLevel: String? = null,
    @SerialName("order_idea") val orderIdea: String,
    val rationale: String = "",
    @SerialName("order_idea_notice") val orderIdeaNotice: String = "Suggested idea only; menu availability and prices are not verified."
)

@Serializable
data class BackendEatingOutResponse(
    @SerialName("search_area") val searchArea: String,
    val venues: List<BackendEatingOutVenueDto> = emptyList()
)

@Serializable
data class BackendPantryItemDto(
    val id: Long,
    val name: String,
    val quantity: String = "",
    val category: String = "Pantry",
    val notes: String = "",
    @SerialName("created_at") val createdAt: Long = 0
)

@Serializable
data class BackendPantryItemMutation(
    val name: String,
    val quantity: String = "",
    val category: String = "Pantry",
    val notes: String = ""
)

@Serializable
data class BackendPantryCategoryMutation(val category: String)

@Serializable
data class BackendRecipeSuggestionRequest(
    val count: Int = 5,
    @SerialName("max_additional_ingredients") val maxAdditionalIngredients: Int = 5,
    @SerialName("meal_type") val mealType: String? = null
)

@Serializable
data class BackendRecipeIngredientDto(
    val name: String,
    val quantity: String = ""
)

@Serializable
data class BackendRecipeSuggestionDto(
    val title: String,
    val description: String = "",
    @SerialName("meal_type") val mealType: String = "OTHER",
    @SerialName("prep_time_minutes") val prepTimeMinutes: Int? = null,
    @SerialName("cook_time_minutes") val cookTimeMinutes: Int? = null,
    val servings: Int = 1,
    @SerialName("ingredients_available") val ingredientsAvailable: List<BackendRecipeIngredientDto> = emptyList(),
    @SerialName("ingredients_to_get") val ingredientsToGet: List<BackendRecipeIngredientDto> = emptyList(),
    val instructions: List<String> = emptyList(),
    val rationale: String = ""
)

@Serializable
data class BackendRecipeSuggestionResponse(
    val recipes: List<BackendRecipeSuggestionDto> = emptyList()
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
data class BackendMealLogDto(
    val id: Long? = null,
    val title: String,
    val description: String = "",
    val source: String = "COOKED",
    @SerialName("meal_type") val mealType: String? = null,
    @SerialName("restaurant_name") val restaurantName: String? = null,
    val timestamp: Long = 0,
    val ingredients: List<String> = emptyList(),
    val adjustments: String? = null,
    val calories: Int? = null,
    @SerialName("sugar_grams") val sugarGrams: Float? = null
)

@Serializable
data class BackendHealthLogDto(
    val id: Long? = null,
    @SerialName("meal_log_id") val mealLogId: Long? = null,
    @SerialName("meal_title") val mealTitle: String? = null,
    val timestamp: Long = 0,
    @SerialName("energy_level") val energyLevel: Int = 3,
    @SerialName("digestion_status") val digestionStatus: String = "Normal",
    @SerialName("blood_sugar_status") val bloodSugarStatus: String? = null,
    @SerialName("blood_sugar_value") val bloodSugarValue: Float? = null,
    val weight: Float? = null,
    val symptoms: List<String> = emptyList(),
    @SerialName("feedback_notes") val feedbackNotes: String = ""
)

@Serializable
data class BackendMealLogMutation(
    val title: String,
    val description: String = "",
    val source: String = "COOKED",
    @SerialName("meal_type") val mealType: String? = null,
    @SerialName("restaurant_name") val restaurantName: String? = null,
    val timestamp: Long? = null,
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

@Serializable
data class MealIdeaRequest(@SerialName("meal_type") val mealType: String, val request: String? = null)

@Serializable
data class MealIdeaIngredient(val name: String, val quantity: String)

@Serializable
data class MealIdeaDto(
    val title: String,
    @SerialName("meal_type") val mealType: String,
    val summary: String,
    val ingredients: List<MealIdeaIngredient>,
    val instructions: List<String>,
    @SerialName("estimated_calories") val calories: Int,
    @SerialName("estimated_sugar_grams") val sugar: Float,
    @SerialName("estimated_protein_grams") val protein: Float,
    @SerialName("estimated_carbs_grams") val carbs: Float,
    @SerialName("estimated_fat_grams") val fat: Float,
    val rationale: String
)

@Serializable
data class PersonaSummary(
    @SerialName("food_preferences") val foodPreferences: List<String>,
    val routines: List<String>,
    @SerialName("uncertain_hypotheses") val uncertainHypotheses: List<String>,
    @SerialName("max_grocery_items") val maxGroceryItems: Int? = null,
    @SerialName("venue_search_area") val venueSearchArea: String? = null
)

@Serializable
data class PersonaDto(
    val summary: PersonaSummary? = null,
    val status: String,
    val error: String? = null,
    @SerialName("source_revision") val sourceRevision: Long,
    @SerialName("generated_revision") val generatedRevision: Long? = null,
    @SerialName("updated_at") val updatedAt: Long? = null,
    @SerialName("effective_max_grocery_items") val effectiveMaxGroceryItems: Int? = null
)

@Serializable
data class PersonaFeedback(val text: String)

@Serializable
data class ClearedGroceries(@SerialName("removed_ids") val removedIds: List<Long>)

@Serializable
data class GroceryQuantity(val quantity: String)

@Serializable
data class PurchaseRequest(
    @SerialName("is_purchased") val isPurchased: Boolean,
    @SerialName("final_quantity") val finalQuantity: String? = null,
    @SerialName("pantry_item_id") val pantryItemId: Long? = null,
    @SerialName("pantry_version") val pantryVersion: Long? = null,
    @SerialName("purchase_quantity") val purchaseQuantity: String? = null
)

@Serializable
data class PurchasePantryItem(val id: Long, val name: String, val quantity: String, val version: Long)

@Serializable
data class PurchaseConflict(
    val code: String,
    @SerialName("pantry_item") val pantryItem: PurchasePantryItem? = null,
    @SerialName("purchase_quantity") val purchaseQuantity: String? = null,
    val message: String? = null
)

@Serializable
data class PurchaseError(val detail: PurchaseConflict)

sealed interface PurchaseResult {
    data class Success(val item: BackendGroceryDto) : PurchaseResult
    data class Conflict(val detail: PurchaseConflict) : PurchaseResult
}

open class BackendApiService(
    private val configuredUrl: String = BuildConfig.BACKEND_BASE_URL
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS) // Fast 3-second connection failover
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    companion object {
        @Volatile
        var customDebugUrl: String? = null

        @Volatile
        private var lastWorkingUrl: String? = null

        fun setDebugBaseUrl(url: String?) {
            customDebugUrl = url?.trim()?.ifBlank { null }?.let {
                if (!it.startsWith("http://") && !it.startsWith("https://")) "http://$it" else it
            }
            lastWorkingUrl = null
        }
    }

    private data class HttpResult(val code: Int, val body: String)

    private suspend fun requestJson(
        idToken: String,
        path: String,
        method: String,
        payload: String? = null,
        useConfiguredServer: Boolean = false
    ): HttpResult = withContext(Dispatchers.IO) {
        val requestFromUrl: (String) -> HttpResult? = { url ->
            val builder = Request.Builder().url("$url/api/$path").header("Authorization", "Bearer $idToken")
            val requestBody = (payload ?: "").toRequestBody("application/json".toMediaType())
            val request = when (method) {
                "POST" -> builder.post(requestBody)
                "PATCH" -> builder.patch(requestBody)
                "DELETE" -> builder.delete()
                else -> builder.get()
            }.build()
            client.newCall(request).execute().use { HttpResult(it.code, it.body?.string().orEmpty()) }
        }
        val result = if (useConfiguredServer) {
            runCatching { requestFromUrl(configuredUrl) }.getOrNull()
        } else {
            tryAllUrls(requestFromUrl)
        }
        result ?: throw IllegalStateException("Could not reach the server. Check your connection.")
    }

    private fun requireSuccess(result: HttpResult): String {
        if (result.code !in 200..299) {
            val detail = runCatching { json.parseToJsonElement(result.body).jsonObject["detail"] }.getOrNull()
            val message = runCatching { detail?.jsonPrimitive?.content }.getOrNull()
                ?: runCatching { detail?.jsonObject?.get("message")?.jsonPrimitive?.content }.getOrNull()
            throw IllegalStateException(message ?: "Server request failed (${result.code}).")
        }
        return result.body
    }

    suspend fun mealIdea(token: String, request: MealIdeaRequest): MealIdeaDto =
        json.decodeFromString(requireSuccess(requestJson(token, "meal-ideas", "POST", json.encodeToString(request))))

    suspend fun persona(token: String): PersonaDto =
        json.decodeFromString(requireSuccess(requestJson(token, "user/persona", "GET", useConfiguredServer = true)))

    suspend fun fetchInventoryBudget(token: String): BackendInventoryBudgetDto =
        json.decodeFromString(requireSuccess(requestJson(token, "inventory/budget", "GET")))

    suspend fun personaFeedback(token: String, text: String): PersonaDto =
        json.decodeFromString(requireSuccess(requestJson(token, "user/persona/feedback", "POST", json.encodeToString(PersonaFeedback(text)), useConfiguredServer = true)))

    suspend fun retryPersona(token: String): PersonaDto =
        json.decodeFromString(requireSuccess(requestJson(token, "user/persona/retry", "POST", "{}", useConfiguredServer = true)))

    suspend fun purchaseGrocery(token: String, id: Long, request: PurchaseRequest): PurchaseResult {
        val result = requestJson(token, "groceries/$id/purchase", "POST", json.encodeToString(request))
        if (result.code == 409) {
            return PurchaseResult.Conflict(json.decodeFromString<PurchaseError>(result.body).detail)
        }
        return PurchaseResult.Success(json.decodeFromString(requireSuccess(result)))
    }

    suspend fun deleteGrocery(token: String, id: Long) {
        requireSuccess(requestJson(token, "groceries/$id", "DELETE"))
    }

    suspend fun clearCheckedGroceries(token: String): ClearedGroceries =
        json.decodeFromString(requireSuccess(requestJson(token, "plans/current/groceries/checked", "DELETE")))

    open suspend fun updateGroceryQuantity(token: String, id: Long, quantity: String) {
        requireSuccess(requestJson(token, "groceries/$id", "PATCH", json.encodeToString(GroceryQuantity(quantity))))
    }

    private suspend fun <T> tryAllUrls(action: (baseUrl: String) -> T?): T? {
        val urlsToTry = listOfNotNull(
            customDebugUrl,
            lastWorkingUrl,
            configuredUrl,
            "http://10.0.0.5:8001"
        ).distinct()

        for (url in urlsToTry) {
            try {
                val result = action(url)
                if (result != null) {
                    lastWorkingUrl = url
                    return result
                }
            } catch (e: Exception) {
                android.util.Log.w("BackendApiService", "Failed connecting to $url: ${e.message}")
            }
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
            dailyCalories = profile.dailyCalorieTarget,
            venueSearchArea = profile.venueSearchArea,
            maxGroceryItems = profile.maxGroceryItems,
            updatedAt = profile.updatedAt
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

    suspend fun fetchPantry(idToken: String): List<BackendPantryItemDto>? = withContext(Dispatchers.IO) {
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/pantry")
                .header("Authorization", "Bearer $idToken")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val responseBody = resp.body?.string() ?: return@use null
                json.decodeFromString<List<BackendPantryItemDto>>(responseBody)
            }
        }
    }

    suspend fun addPantryItem(idToken: String, item: BackendPantryItemMutation): BackendPantryItemDto? = withContext(Dispatchers.IO) {
        val body = json.encodeToString(item).toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/pantry")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val responseBody = resp.body?.string() ?: return@use null
                json.decodeFromString<BackendPantryItemDto>(responseBody)
            }
        }
    }

    suspend fun updatePantryCategory(idToken: String, itemId: Long, category: String): BackendPantryItemDto =
        json.decodeFromString(requireSuccess(requestJson(idToken, "pantry/$itemId", "PATCH", json.encodeToString(BackendPantryCategoryMutation(category)))))

    suspend fun deletePantryItem(idToken: String, itemId: Long): Boolean = withContext(Dispatchers.IO) {
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/pantry/$itemId")
                .header("Authorization", "Bearer $idToken")
                .delete()
                .build()
            client.newCall(req).execute().use { if (it.isSuccessful) true else null }
        } ?: false
    }

    suspend fun suggestRecipes(
        idToken: String,
        request: BackendRecipeSuggestionRequest
    ): BackendRecipeSuggestionResponse? = withContext(Dispatchers.IO) {
        val body = json.encodeToString(request).toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/recipes/suggest")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val responseBody = resp.body?.string() ?: return@use null
                json.decodeFromString<BackendRecipeSuggestionResponse>(responseBody)
            }
        }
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

    open suspend fun fetchCurrentPlan(idToken: String): BackendWeeklyPlanDto? = withContext(Dispatchers.IO) {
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
        forceRegenerate: Boolean,
        weekStartDate: Long? = null
    ): BackendWeeklyPlanDto? = withContext(Dispatchers.IO) {
        val payload = BackendPlanGenerationRequest(forceRegenerate, weekStartDate)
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

    suspend fun planMealsFromGroceries(idToken: String): BackendWeeklyPlanDto = withContext(Dispatchers.IO) {
        var failure: String? = null
        val plan = tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/plans/current/plan-meals")
                .header("Authorization", "Bearer $idToken")
                .post(ByteArray(0).toRequestBody(null))
                .build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string()
                if (!resp.isSuccessful) {
                    failure = text?.let {
                        runCatching { json.parseToJsonElement(it).jsonObject["detail"]?.jsonPrimitive?.content }.getOrNull()
                    }
                    return@use null
                }
                text?.let { json.decodeFromString<BackendWeeklyPlanDto>(it) }
            }
        }
        plan ?: throw IllegalStateException(failure ?: "Could not plan meals. Check your connection and try again.")
    }

    suspend fun removeCurrentGrocery(idToken: String, item: BackendGroceryMutation): Boolean = withContext(Dispatchers.IO) {
        val body = json.encodeToString(item).toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/plans/current/groceries/remove")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { if (it.isSuccessful) true else null }
        } ?: false
    }

    suspend fun findEatingOutAlternatives(
        idToken: String,
        dayOfWeek: Int,
        mealType: String,
        limit: Int = 5
    ): BackendEatingOutResponse? = withContext(Dispatchers.IO) {
        val body = json.encodeToString(BackendEatingOutRequest(limit))
            .toRequestBody("application/json".toMediaType())
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/plans/current/meals/$dayOfWeek/${mealType.lowercase()}/eating-out")
                .header("Authorization", "Bearer $idToken")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val responseBody = resp.body?.string() ?: return@use null
                json.decodeFromString<BackendEatingOutResponse>(responseBody)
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

    suspend fun fetchAllergies(idToken: String): List<BackendAllergyDto>? = withContext(Dispatchers.IO) {
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/allergies")
                .header("Authorization", "Bearer $idToken")
                .get()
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

    suspend fun fetchMealLogs(idToken: String): List<BackendMealLogDto>? = withContext(Dispatchers.IO) {
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/meal-logs")
                .header("Authorization", "Bearer $idToken")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val responseBody = resp.body?.string() ?: return@use null
                json.decodeFromString<List<BackendMealLogDto>>(responseBody)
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

    suspend fun fetchHealthLogs(idToken: String): List<BackendHealthLogDto>? = withContext(Dispatchers.IO) {
        tryAllUrls { url ->
            val req = Request.Builder()
                .url("$url/api/health-logs")
                .header("Authorization", "Bearer $idToken")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val responseBody = resp.body?.string() ?: return@use null
                json.decodeFromString<List<BackendHealthLogDto>>(responseBody)
            }
        }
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
            stage = plan.stage,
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
                    isCompleted = it.isCompleted,
                    adjustmentFeedback = it.adjustmentFeedback
                )
            },
            groceries = groceries.map {
                BackendGroceryDto(
                    name = it.name,
                    quantity = it.quantity,
                    category = it.category,
                    isPurchased = it.isPurchased,
                    isManual = it.isManual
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
