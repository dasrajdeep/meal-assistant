package com.fiber.mymeals.data.repository

import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.model.*
import com.fiber.mymeals.data.remote.OpenAIService
import com.fiber.mymeals.util.DateUtils
import kotlinx.coroutines.flow.Flow

class MealRepository(
    private val database: MealDatabase,
    private val openAIService: OpenAIService = OpenAIService()
) {
    val activeWeeklyPlan: Flow<WeeklyPlan?> = database.weeklyPlanDao().getActivePlan()
    val allMealRecords: Flow<List<MealRecord>> = database.mealRecordDao().getAllMeals()
    val allHealthLogs: Flow<List<HealthLog>> = database.healthDao().getAllLogs()
    val activeAllergies: Flow<List<AllergyIntoleranceRecord>> = database.allergyDao().getActiveAllergens()
    val userProfile: Flow<UserProfile?> = database.profileDao().getProfile()

    fun getPlannedMealsForWeek(planId: Long): Flow<List<PlannedMeal>> =
        database.plannedMealDao().getMealsForPlan(planId)

    fun getGroceryItemsForWeek(planId: Long): Flow<List<GroceryItem>> =
        database.groceryDao().getItemsForPlan(planId)

    suspend fun checkOrGenerateCurrentWeekPlan(forceRegenerate: Boolean = false): WeeklyPlan {
        val currentSaturday = DateUtils.getStartOfCurrentWeekSaturday()
        val existingPlan = database.weeklyPlanDao().getPlanForStartDate(currentSaturday)

        if (existingPlan != null && !forceRegenerate) {
            database.weeklyPlanDao().deactivateOtherPlans(existingPlan.id)
            return existingPlan
        }

        // Fetch context for AI prompt
        val profile = database.profileDao().getProfileSync() ?: UserProfile()
        val allergies = database.allergyDao().getActiveAllergensSync()
        val recentMeals = database.mealRecordDao().getRecentMeals()
        val recentAdjustments = database.plannedMealDao().getRecentlyCompletedMeals()
        val recentLogs = database.healthDao().getRecentLogs()

        val response = openAIService.generateWeeklyMealPlan(
            goal = profile.primaryGoal,
            nativeCuisine = profile.nativeCuisine,
            stapleFoods = profile.stapleFoods,
            breakfastPreferences = profile.breakfastPreferences,
            typicalIngredients = profile.typicalIngredients,
            customNotes = profile.customNotes,
            allergies = allergies,
            recentEatenMeals = recentMeals,
            recentMealAdjustments = recentAdjustments,
            recentHealthLogs = recentLogs
        )

        val newPlan = WeeklyPlan(
            weekStartDate = currentSaturday,
            summary = response.summary.ifBlank { "Weekly Meal Plan for ${DateUtils.formatDate(currentSaturday)}" },
            isActive = true
        )

        val planId = database.weeklyPlanDao().insertPlan(newPlan)
        database.weeklyPlanDao().deactivateOtherPlans(planId)

        // Convert days & meals
        val plannedMeals = mutableListOf<PlannedMeal>()
        for (day in response.days) {
            for (m in day.meals) {
                val type = try {
                    MealType.valueOf(m.mealType.uppercase())
                } catch (_: Exception) {
                    MealType.LUNCH
                }
                plannedMeals.add(
                    PlannedMeal(
                        weeklyPlanId = planId,
                        dayOfWeek = day.dayOffset.coerceIn(0, 6),
                        mealType = type,
                        title = m.title,
                        description = m.description,
                        ingredients = m.ingredients,
                        instructions = m.instructions,
                        prepTimeMinutes = m.prepTimeMinutes,
                        cookTimeMinutes = m.cookTimeMinutes,
                        servings = m.servings,
                        estimatedCalories = m.estimatedCalories,
                        estimatedSugarGrams = m.estimatedSugarGrams,
                        estimatedProteinGrams = m.estimatedProteinGrams,
                        estimatedCarbsGrams = m.estimatedCarbsGrams,
                        estimatedFatGrams = m.estimatedFatGrams,
                        rationale = m.rationale
                    )
                )
            }
        }

        database.plannedMealDao().insertMeals(plannedMeals)

        // Insert grocery items
        val groceryItems = response.groceryList.map {
            GroceryItem(
                weeklyPlanId = planId,
                name = it.name,
                quantity = it.quantity,
                category = it.category.ifBlank { "Pantry" },
                isPurchased = false
            )
        }
        database.groceryDao().clearItemsForPlan(planId)
        database.groceryDao().insertItems(groceryItems)

        return newPlan.copy(id = planId)
    }

    suspend fun completePlannedMeal(meal: PlannedMeal, isCompleted: Boolean, adjustmentFeedback: String?) {
        database.plannedMealDao().updateMealCompletion(
            mealId = meal.id,
            isCompleted = isCompleted,
            adjustment = adjustmentFeedback,
            timestamp = if (isCompleted) System.currentTimeMillis() else null
        )

        if (isCompleted) {
            // Also add a MealRecord so health logs and history reflect it
            database.mealRecordDao().insertMeal(
                MealRecord(
                    title = meal.title,
                    description = meal.description,
                    source = MealSource.PLANNED,
                    ingredients = meal.ingredients,
                    adjustments = adjustmentFeedback,
                    calories = meal.estimatedCalories,
                    sugarGrams = meal.estimatedSugarGrams
                )
            )
        }
    }

    suspend fun customizeMealWithFeedback(meal: PlannedMeal, userFeedback: String): PlannedMeal {
        val profile = database.profileDao().getProfileSync() ?: UserProfile()
        val allergies = database.allergyDao().getActiveAllergensSync()

        val updatedDto = openAIService.updateSingleMealWithPreferences(
            currentMeal = meal,
            userPreferencesPrompt = userFeedback,
            goal = profile.primaryGoal,
            nativeCuisine = profile.nativeCuisine,
            allergies = allergies
        )

        val updatedMeal = meal.copy(
            title = updatedDto.title,
            description = updatedDto.description,
            ingredients = updatedDto.ingredients,
            instructions = updatedDto.instructions,
            prepTimeMinutes = updatedDto.prepTimeMinutes,
            cookTimeMinutes = updatedDto.cookTimeMinutes,
            servings = updatedDto.servings,
            estimatedCalories = updatedDto.estimatedCalories,
            estimatedSugarGrams = updatedDto.estimatedSugarGrams,
            estimatedProteinGrams = updatedDto.estimatedProteinGrams,
            estimatedCarbsGrams = updatedDto.estimatedCarbsGrams,
            estimatedFatGrams = updatedDto.estimatedFatGrams,
            rationale = updatedDto.rationale,
            adjustmentFeedback = "Updated to: $userFeedback"
        )

        database.plannedMealDao().updateMeal(updatedMeal)
        return updatedMeal
    }

    suspend fun toggleGroceryPurchased(itemId: Long, isPurchased: Boolean) {
        database.groceryDao().updateItemPurchased(itemId, isPurchased)
    }

    suspend fun addCustomGroceryItem(planId: Long, name: String, category: String) {
        database.groceryDao().insertSingleItem(
            GroceryItem(
                weeklyPlanId = planId,
                name = name,
                category = category
            )
        )
    }

    suspend fun logMeal(meal: MealRecord): Long {
        return database.mealRecordDao().insertMeal(meal)
    }

    suspend fun logHealthResponse(healthLog: HealthLog): Long {
        val logId = database.healthDao().insertLog(healthLog)

        // Trigger symptom & allergy correlation check
        checkAllergyCorrelations()

        return logId
    }

    private suspend fun checkAllergyCorrelations() {
        val recentLogs = database.healthDao().getRecentLogs()
        val problemLogs = recentLogs.filter {
            it.digestionStatus in listOf("Bloated", "Cramps", "Acid Reflux", "Heavy") ||
                    it.symptoms.isNotEmpty() ||
                    it.bloodSugarStatus == "High Spike"
        }

        if (problemLogs.isNotEmpty()) {
            val meals = database.mealRecordDao().getRecentMeals()
            val paired = mutableListOf<Pair<MealRecord, HealthLog>>()
            for (pLog in problemLogs) {
                val matchedMeal = meals.find { it.id == pLog.mealRecordId }
                    ?: meals.minByOrNull { kotlin.math.abs(it.timestamp - pLog.timestamp) }
                if (matchedMeal != null) {
                    paired.add(matchedMeal to pLog)
                }
            }

            val existingAllergies = database.allergyDao().getActiveAllergensSync()
            val detected = openAIService.analyzeFeedbackForAllergies(paired, existingAllergies)
            for (d in detected) {
                val alreadyExists = existingAllergies.any { it.allergen.equals(d.allergen, ignoreCase = true) }
                if (!alreadyExists) {
                    database.allergyDao().insertAllergen(
                        AllergyIntoleranceRecord(
                            allergen = d.allergen,
                            severity = d.severity,
                            detectedReason = d.reason,
                            isActive = true
                        )
                    )
                }
            }
        }
    }

    suspend fun confirmAllergy(id: Long) {
        database.allergyDao().confirmAllergen(id)
    }

    suspend fun dismissAllergy(id: Long) {
        database.allergyDao().deactivateAllergen(id)
    }

    suspend fun addManualAllergy(allergen: String, notes: String) {
        database.allergyDao().insertAllergen(
            AllergyIntoleranceRecord(
                allergen = allergen,
                severity = "CONFIRMED",
                detectedReason = notes,
                isActive = true
            )
        )
    }

    suspend fun updateProfile(profile: UserProfile) {
        database.profileDao().saveProfile(profile)
    }

    suspend fun getProfileSync(): UserProfile? {
        return database.profileDao().getProfileSync()
    }
}
