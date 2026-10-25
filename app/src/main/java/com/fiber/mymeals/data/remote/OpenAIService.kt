package com.fiber.mymeals.data.remote

import com.fiber.mymeals.BuildConfig
import com.fiber.mymeals.data.model.*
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
data class OpenAIChatRequest(
    val model: String = "gpt-4o",
    val messages: List<OpenAIMessage>,
    @SerialName("response_format")
    val responseFormat: ResponseFormat? = null,
    val temperature: Double = 0.7
)

@Serializable
data class ResponseFormat(
    val type: String = "json_object"
)

@Serializable
data class OpenAIMessage(
    val role: String,
    val content: String
)

@Serializable
data class OpenAIChatResponse(
    val choices: List<OpenAIChoice> = emptyList()
)

@Serializable
data class OpenAIChoice(
    val message: OpenAIMessage
)

// DTO for structured 7-day meal plan & grocery list
@Serializable
data class WeeklyPlanResponseDto(
    val summary: String = "",
    val days: List<PlanDayDto> = emptyList(),
    val groceryList: List<GroceryItemDto> = emptyList()
)

@Serializable
data class PlanDayDto(
    val dayOffset: Int, // 0 for Saturday, 1 for Sunday, ..., 6 for Friday
    val dayName: String, // "Saturday", etc.
    val meals: List<PlanMealDto> = emptyList()
)

@Serializable
data class PlanMealDto(
    val mealType: String, // "BREAKFAST", "LUNCH", "DINNER", "SNACK"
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
    val rationale: String = ""
)

@Serializable
data class GroceryItemDto(
    val name: String,
    val quantity: String = "",
    val category: String = "Pantry" // Produce, Meats & Proteins, Dairy & Substitutes, Pantry, Snacks/Other
)

@Serializable
data class AllergyDetectionResponseDto(
    val detectedItems: List<AllergyItemDto> = emptyList()
)

@Serializable
data class AllergyItemDto(
    val allergen: String,
    val severity: String = "SUSPECTED", // SUSPECTED or CONFIRMED
    val reason: String
)

class OpenAIService(
    private val apiKey: String = BuildConfig.OPENAI_API_KEY
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    suspend fun generateWeeklyMealPlan(
        goal: String,
        nativeCuisine: String = "",
        stapleFoods: String = "",
        breakfastPreferences: String = "",
        typicalIngredients: String = "",
        customNotes: String,
        allergies: List<AllergyIntoleranceRecord>,
        recentEatenMeals: List<MealRecord>,
        recentMealAdjustments: List<PlannedMeal>,
        recentHealthLogs: List<HealthLog>
    ): WeeklyPlanResponseDto = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            throw IllegalStateException("OpenAI API key is missing. Please verify llm.json.")
        }

        val prompt = buildString {
            appendLine("You are an expert personalized clinical nutritionist and chef.")
            appendLine("Generate a complete 7-day meal plan from Saturday (dayOffset=0) to Friday (dayOffset=6), plus an aggregated grocery list.")
            appendLine()
            appendLine("USER HEALTH GOALS & CULINARY PROFILE:")
            appendLine("- Primary Goal: $goal")
            if (nativeCuisine.isNotBlank()) {
                appendLine("- Native / Preferred Cuisine: $nativeCuisine")
            }
            if (stapleFoods.isNotBlank()) {
                appendLine("- Favorite Staple Foods: $stapleFoods")
            }
            if (breakfastPreferences.isNotBlank()) {
                appendLine("- Breakfast Preferences: $breakfastPreferences")
            }
            if (typicalIngredients.isNotBlank()) {
                appendLine("- Typical Pantry & Cooking Ingredients: $typicalIngredients")
            }
            if (customNotes.isNotBlank()) {
                appendLine("- Additional Preferences & Dietary Notes: $customNotes")
            }
            appendLine()
            appendLine("STRICT ALLERGIES & INTOLERANCES TO EXCLUDE:")
            if (allergies.isEmpty()) {
                appendLine("None reported yet.")
            } else {
                allergies.forEach {
                    appendLine("- ${it.allergen} (${it.severity}): ${it.detectedReason}")
                }
            }
            appendLine()
            appendLine("USER'S RECENT ADJUSTMENT FEEDBACK ON PAST MEALS:")
            if (recentMealAdjustments.isEmpty()) {
                appendLine("No past adjustments logged.")
            } else {
                recentMealAdjustments.forEach { meal ->
                    if (!meal.adjustmentFeedback.isNullOrBlank()) {
                        appendLine("- Meal '${meal.title}': user adjustment/feedback: ${meal.adjustmentFeedback}")
                    }
                }
            }
            appendLine()
            appendLine("RECENT MEALS EATEN (INCLUDING RESTAURANTS/EATING OUT):")
            if (recentEatenMeals.isEmpty()) {
                appendLine("No recent meals recorded.")
            } else {
                recentEatenMeals.take(10).forEach { m ->
                    val type = if (m.source == MealSource.EATEN_OUT) "Eaten out at ${m.restaurantName ?: "restaurant"}" else "Home cooked"
                    appendLine("- ${m.title} ($type). Ingredients: ${m.ingredients.joinToString()}. ${m.adjustments ?: ""}")
                }
            }
            appendLine()
            appendLine("RECENT HEALTH SYMPTOMS & DIGESTION LOGS:")
            if (recentHealthLogs.isEmpty()) {
                appendLine("No adverse symptoms reported.")
            } else {
                recentHealthLogs.take(10).forEach { h ->
                    val symp = if (h.symptoms.isNotEmpty()) "Symptoms: ${h.symptoms.joinToString()}" else ""
                    appendLine("- Energy: ${h.energyLevel}/5, Digestion: ${h.digestionStatus}, Sugar: ${h.bloodSugarStatus ?: "N/A"}. $symp Notes: ${h.feedbackNotes}")
                }
            }
            appendLine()
            appendLine("INSTRUCTIONS:")
            appendLine("1. Strictly tailor the meals to the user's primary goal and honor their native cuisine ($nativeCuisine), favorite staples ($stapleFoods), breakfast preferences ($breakfastPreferences), and typical ingredients ($typicalIngredients). Ensure the recipes feel authentic, comforting, and culturally aligned while strictly meeting their nutritional goals.")
            appendLine("2. Avoid all foods listed in allergies/intolerances.")
            appendLine("3. Provide 3 meals (BREAKFAST, LUNCH, DINNER) and 1 optional SNACK for each day (dayOffset 0=Saturday to 6=Friday).")
            appendLine("4. Each meal MUST have complete, step-by-step cooking 'instructions' and an itemized 'ingredients' list with quantities, plus prepTimeMinutes, cookTimeMinutes, and servings.")
            appendLine("5. Aggregate ALL required ingredients into a categorized 'groceryList' (categories: Produce, Meats & Proteins, Dairy & Substitutes, Pantry, Snacks/Other) with practical quantities.")
            appendLine("6. Return strictly a JSON object adhering to this schema:")
            appendLine("""
                {
                   "summary": "7-day plan tailored to ...",
                   "days": [
                      {
                         "dayOffset": 0,
                         "dayName": "Saturday",
                         "meals": [
                            {
                               "mealType": "BREAKFAST",
                               "title": "Avocado & Spinach Scramble",
                               "description": "Fluffy eggs scrambled with fresh baby spinach and topped with sliced ripe avocado.",
                               "ingredients": ["3 large eggs", "1 cup fresh baby spinach", "1/2 ripe avocado", "1 tbsp extra virgin olive oil", "Pinch of salt and black pepper"],
                               "instructions": [
                                  "Heat olive oil in a non-stick skillet over medium heat.",
                                  "Add baby spinach and sauté for 1-2 minutes until gently wilted.",
                                  "Whisk the eggs with a pinch of salt and pepper, then pour into the skillet.",
                                  "Gently stir the eggs until just cooked through and creamy.",
                                  "Transfer to a plate and serve topped with sliced fresh avocado."
                               ],
                               "prepTimeMinutes": 5,
                               "cookTimeMinutes": 5,
                               "servings": 1,
                               "estimatedCalories": 420,
                               "estimatedSugarGrams": 2.0,
                               "estimatedProteinGrams": 22.0,
                               "estimatedCarbsGrams": 6.0,
                               "estimatedFatGrams": 34.0,
                               "rationale": "High in healthy fats and protein with virtually zero sugar to support sustained morning energy."
                            }
                         ]
                      }
                   ],
                   "groceryList": [
                      {
                         "name": "Eggs",
                         "quantity": "2 dozen",
                         "category": "Dairy & Substitutes"
                      }
                   ]
                }
            """.trimIndent())
        }

        val requestPayload = OpenAIChatRequest(
            model = "gpt-4o",
            messages = listOf(
                OpenAIMessage("system", "You are an AI nutritionist and culinary expert. Always respond with valid JSON."),
                OpenAIMessage("user", prompt)
            ),
            responseFormat = ResponseFormat("json_object")
        )

        val body = json.encodeToString(requestPayload)
            .toRequestBody("application/json".toMediaType())

        val request = Request.Builder()
            .url("https://api.openai.com/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(body)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val errorBody = response.body?.string() ?: ""
                throw RuntimeException("OpenAI API call failed with code ${response.code}: $errorBody")
            }
            val responseText = response.body?.string() ?: throw RuntimeException("Empty response from OpenAI")
            val chatResponse = json.decodeFromString<OpenAIChatResponse>(responseText)
            val content = chatResponse.choices.firstOrNull()?.message?.content
                ?: throw RuntimeException("No choice content returned by OpenAI")
            json.decodeFromString<WeeklyPlanResponseDto>(content)
        }
    }

    suspend fun updateSingleMealWithPreferences(
        currentMeal: PlannedMeal,
        userPreferencesPrompt: String,
        goal: String,
        nativeCuisine: String,
        allergies: List<AllergyIntoleranceRecord>
    ): PlanMealDto = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            throw IllegalStateException("OpenAI API key is missing. Please verify llm.json.")
        }

        val prompt = buildString {
            appendLine("You are an expert personalized chef and clinical nutritionist.")
            appendLine("The user wants to replace or customize a specific meal in their weekly plan based on their feedback/preferences.")
            appendLine()
            appendLine("CURRENT MEAL:")
            appendLine("- Meal Type: ${currentMeal.mealType.name}")
            appendLine("- Title: ${currentMeal.title}")
            appendLine("- Description: ${currentMeal.description}")
            appendLine("- Ingredients: ${currentMeal.ingredients.joinToString()}")
            appendLine("- Current Instructions: ${currentMeal.instructions.joinToString(" | ")}")
            appendLine()
            appendLine("USER PREFERENCE / FEEDBACK FOR THIS MEAL:")
            appendLine("\"$userPreferencesPrompt\"")
            appendLine()
            appendLine("NUTRITIONAL GOAL: $goal")
            if (nativeCuisine.isNotBlank()) appendLine("NATIVE CUISINE: $nativeCuisine")
            if (allergies.isNotEmpty()) {
                appendLine("ALLERGIES TO EXCLUDE: ${allergies.joinToString { it.allergen }}")
            }
            appendLine()
            appendLine("INSTRUCTIONS:")
            appendLine("1. Update this meal according to the user's specific feedback (e.g. swap ingredients, make it faster, make it spicier, swap protein source, change cooking method, or completely replace with an alternative dish matching their preference).")
            appendLine("2. Keep it aligned with their health goal ($goal) and avoid any allergens.")
            appendLine("3. Provide complete step-by-step 'instructions' and full itemized 'ingredients' list with quantities.")
            appendLine("4. Return strictly a JSON object adhering to this schema:")
            appendLine("""
                {
                   "mealType": "${currentMeal.mealType.name}",
                   "title": "...",
                   "description": "...",
                   "ingredients": ["...", "..."],
                   "instructions": ["Step 1...", "Step 2..."],
                   "prepTimeMinutes": 10,
                   "cookTimeMinutes": 15,
                   "servings": 1,
                   "estimatedCalories": 450,
                   "estimatedSugarGrams": 2.0,
                   "estimatedProteinGrams": 25.0,
                   "estimatedCarbsGrams": 15.0,
                   "estimatedFatGrams": 20.0,
                   "rationale": "Updated based on user feedback to ..."
                }
            """.trimIndent())
        }

        val requestPayload = OpenAIChatRequest(
            model = "gpt-4o",
            messages = listOf(
                OpenAIMessage("system", "You are an AI chef and nutritionist. Always respond with valid JSON."),
                OpenAIMessage("user", prompt)
            ),
            responseFormat = ResponseFormat("json_object")
        )

        val body = json.encodeToString(requestPayload)
            .toRequestBody("application/json".toMediaType())

        val request = Request.Builder()
            .url("https://api.openai.com/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(body)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val errorBody = response.body?.string() ?: ""
                throw RuntimeException("OpenAI API call failed with code ${response.code}: $errorBody")
            }
            val responseText = response.body?.string() ?: throw RuntimeException("Empty response from OpenAI")
            val chatResponse = json.decodeFromString<OpenAIChatResponse>(responseText)
            val content = chatResponse.choices.firstOrNull()?.message?.content
                ?: throw RuntimeException("No choice content returned by OpenAI")
            json.decodeFromString<PlanMealDto>(content)
        }
    }

    suspend fun analyzeFeedbackForAllergies(
        mealsWithSymptoms: List<Pair<MealRecord, HealthLog>>,
        existingAllergens: List<AllergyIntoleranceRecord>
    ): List<AllergyItemDto> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || mealsWithSymptoms.isEmpty()) {
            return@withContext emptyList()
        }

        val prompt = buildString {
            appendLine("You are an expert allergy and food intolerance diagnostic specialist.")
            appendLine("Analyze the following correlation between meals eaten (both home cooked and eating out) and negative health symptoms (bloating, acid reflux, cramps, headaches, sugar crashes, skin issues).")
            appendLine()
            appendLine("KNOWN ALLERGIES / INTOLERANCES ALREADY TRACKED:")
            existingAllergens.forEach { appendLine("- ${it.allergen} (${it.severity})") }
            appendLine()
            appendLine("CORRELATED MEAL AND SYMPTOM EVENTS:")
            mealsWithSymptoms.forEach { (meal, log) ->
                val place = if (meal.restaurantName != null) " at ${meal.restaurantName}" else ""
                appendLine("Meal: '${meal.title}'$place. Ingredients: ${meal.ingredients.joinToString()}. Adjustments: ${meal.adjustments ?: "None"}")
                appendLine("Symptoms reported: ${log.symptoms.joinToString()}, Digestion: ${log.digestionStatus}, Sugar: ${log.bloodSugarStatus ?: "N/A"}, Notes: ${log.feedbackNotes}")
                appendLine()
            }
            appendLine("Identify if any specific ingredients or food groups repeatedly trigger symptoms and should be tracked as a SUSPECTED allergy/intolerance.")
            appendLine("Return strictly a JSON object:")
            appendLine("""
                {
                   "detectedItems": [
                      {
                         "allergen": "Lactose",
                         "severity": "SUSPECTED",
                         "reason": "Reported severe bloating and stomach cramps following milk-based meal and restaurant cheese dish"
                      }
                   ]
                }
            """.trimIndent())
        }

        val requestPayload = OpenAIChatRequest(
            model = "gpt-4o",
            messages = listOf(
                OpenAIMessage("system", "You are an AI medical and nutritional diagnostician. Always respond with valid JSON."),
                OpenAIMessage("user", prompt)
            ),
            responseFormat = ResponseFormat("json_object")
        )

        val body = json.encodeToString(requestPayload)
            .toRequestBody("application/json".toMediaType())

        val request = Request.Builder()
            .url("https://api.openai.com/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(body)
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val responseText = response.body?.string() ?: return@withContext emptyList()
                val chatResponse = json.decodeFromString<OpenAIChatResponse>(responseText)
                val content = chatResponse.choices.firstOrNull()?.message?.content ?: return@withContext emptyList()
                val result = json.decodeFromString<AllergyDetectionResponseDto>(content)
                result.detectedItems
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
