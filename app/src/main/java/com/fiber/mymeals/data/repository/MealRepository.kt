package com.fiber.mymeals.data.repository

import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.model.*
import com.fiber.mymeals.data.remote.BackendApiService
import com.fiber.mymeals.util.DateUtils
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

class MealRepository(
    private val database: MealDatabase
) {
    private val backendApi = BackendApiService()
    val activeWeeklyPlan: Flow<WeeklyPlan?> = database.weeklyPlanDao().getActivePlan()
    val allMealRecords: Flow<List<MealRecord>> = database.mealRecordDao().getAllMeals()
    val allHealthLogs: Flow<List<HealthLog>> = database.healthDao().getAllLogs()
    val activeAllergies: Flow<List<AllergyIntoleranceRecord>> = database.allergyDao().getActiveAllergens()
    val userProfile: Flow<UserProfile?> = database.profileDao().getProfile()

    fun getPlannedMealsForWeek(planId: Long): Flow<List<PlannedMeal>> =
        database.plannedMealDao().getMealsForPlan(planId)

    fun getGroceryItemsForWeek(planId: Long): Flow<List<GroceryItem>> =
        database.groceryDao().getItemsForPlan(planId)

    suspend fun generateCurrentWeekPlanFromBackend(
        idToken: String,
        forceRegenerate: Boolean
    ): WeeklyPlan {
        // If not forcing regeneration, check local Room database first
        val currentSaturday = DateUtils.getStartOfCurrentWeekSaturday()
        val localExisting = database.weeklyPlanDao().getPlanForStartDate(currentSaturday)
        if (localExisting != null && !forceRegenerate) {
            val localMeals = database.plannedMealDao().getMealsForPlanSync(localExisting.id)
            if (localMeals.isNotEmpty()) {
                return localExisting
            }
        }

        // The backend returns this week's plan if it exists, otherwise generates a new one.
        val remotePlan = BackendApiService().generateCurrentPlan(idToken, forceRegenerate, currentSaturday)
            ?: run {
            if (localExisting != null) return localExisting
            throw IllegalStateException("Could not generate or load the shared meal plan. Check your connection and sign in again.")
        }

        var cachedPlan: WeeklyPlan? = null
        database.withTransaction {
            val planDao = database.weeklyPlanDao()
            val previousPlan = planDao.getPlanForStartDate(remotePlan.weekStartDate)
            val localPlan = WeeklyPlan(
                id = previousPlan?.id ?: 0,
                weekStartDate = remotePlan.weekStartDate,
                summary = remotePlan.summary,
                isActive = true
            )
            val planId = planDao.insertPlan(localPlan)
            planDao.deactivateOtherPlans(planId)
            database.plannedMealDao().deleteMealsForPlan(planId)
            database.groceryDao().clearItemsForPlan(planId)
            database.plannedMealDao().insertMeals(remotePlan.meals.map { meal ->
                val mealType = try {
                    MealType.valueOf(meal.mealType.uppercase())
                } catch (_: IllegalArgumentException) {
                    MealType.LUNCH
                }
                PlannedMeal(
                    weeklyPlanId = planId,
                    dayOfWeek = meal.dayOfWeek,
                    mealType = mealType,
                    title = meal.title,
                    description = meal.description,
                    ingredients = meal.ingredients,
                    instructions = meal.instructions,
                    prepTimeMinutes = meal.prepTimeMinutes,
                    cookTimeMinutes = meal.cookTimeMinutes,
                    servings = meal.servings,
                    estimatedCalories = meal.estimatedCalories,
                    estimatedSugarGrams = meal.estimatedSugarGrams,
                    estimatedProteinGrams = meal.estimatedProteinGrams,
                    estimatedCarbsGrams = meal.estimatedCarbsGrams,
                    estimatedFatGrams = meal.estimatedFatGrams,
                    rationale = meal.rationale,
                    isCompleted = meal.isCompleted,
                    adjustmentFeedback = meal.adjustmentFeedback
                )
            })
            database.groceryDao().insertItems(remotePlan.groceries.map { grocery ->
                GroceryItem(
                    weeklyPlanId = planId,
                    name = grocery.name,
                    quantity = grocery.quantity,
                    category = grocery.category,
                    isPurchased = grocery.isPurchased
                )
            })
            cachedPlan = localPlan.copy(id = planId)
        }
        return checkNotNull(cachedPlan)
    }

    suspend fun syncWithBackend(idToken: String): Boolean {
        return try {
            // 1. Sync User Preferences using timestamp consistency
            val localProfile = database.profileDao().getProfileSync()
            val remotePrefs = backendApi.fetchPreferences(idToken)
            if (remotePrefs != null && localProfile != null) {
                val remoteTs = remotePrefs.updatedAt ?: 0L
                val localTs = localProfile.updatedAt
                if (remoteTs >= localTs) {
                    val synced = localProfile.copy(
                        primaryGoal = remotePrefs.primaryGoal,
                        nativeCuisine = remotePrefs.nativeCuisine,
                        stapleFoods = remotePrefs.stapleFoods,
                        breakfastPreferences = remotePrefs.breakfastPreferences,
                        typicalIngredients = remotePrefs.typicalIngredients,
                        preferredRecipeSources = remotePrefs.preferredRecipeSources,
                        customNotes = remotePrefs.customNotes,
                        dailyCalorieTarget = remotePrefs.dailyCalories,
                        venueSearchArea = remotePrefs.venueSearchArea,
                        updatedAt = remoteTs
                    )
                    database.profileDao().saveProfile(synced)
                } else {
                    backendApi.syncPreferences(idToken, localProfile)
                }
            }

            // 2. Sync active weekly plan if present
            val plan = database.weeklyPlanDao().getAllPlans().firstOrNull { it.isActive }
            if (plan != null) {
                val meals = database.plannedMealDao().getMealsForPlanSync(plan.id)
                val groceries = database.groceryDao().getItemsForPlanSync(plan.id)
                backendApi.syncWeeklyPlan(idToken, plan, meals, groceries)
            }

            // 3. Sync Meal Logs from backend (including meals logged in Web UI)
            val remoteMeals = backendApi.fetchMealLogs(idToken)
            if (remoteMeals != null) {
                val existingLocal = database.mealRecordDao().getAllMealsSync()
                val existingSignatures = existingLocal.map { "${it.title}|${it.timestamp}" }.toSet()

                for (rm in remoteMeals) {
                    val sig = "${rm.title}|${rm.timestamp}"
                    if (sig !in existingSignatures) {
                        val mealSource = try {
                            MealSource.valueOf(rm.source.uppercase())
                        } catch (_: Exception) {
                            MealSource.COOKED
                        }
                        database.mealRecordDao().insertMeal(
                            MealRecord(
                                title = rm.title,
                                description = rm.description,
                                source = mealSource,
                                restaurantName = rm.restaurantName,
                                timestamp = if (rm.timestamp > 0) rm.timestamp else System.currentTimeMillis(),
                                ingredients = rm.ingredients,
                                adjustments = rm.adjustments,
                                calories = rm.calories,
                                sugarGrams = rm.sugarGrams
                            )
                        )
                    }
                }
            }

            // 3. Sync Health Logs from backend
            val remoteHealth = backendApi.fetchHealthLogs(idToken)
            if (remoteHealth != null) {
                val existingHealth = database.healthDao().getAllLogsSync()
                val existingHealthSignatures = existingHealth.map { "${it.mealTitle}|${it.timestamp}" }.toSet()

                for (rh in remoteHealth) {
                    val sig = "${rh.mealTitle}|${rh.timestamp}"
                    if (sig !in existingHealthSignatures) {
                        database.healthDao().insertLog(
                            HealthLog(
                                mealTitle = rh.mealTitle,
                                timestamp = if (rh.timestamp > 0) rh.timestamp else System.currentTimeMillis(),
                                energyLevel = rh.energyLevel,
                                digestionStatus = rh.digestionStatus,
                                bloodSugarStatus = rh.bloodSugarStatus,
                                bloodSugarValue = rh.bloodSugarValue,
                                weight = rh.weight,
                                symptoms = rh.symptoms,
                                feedbackNotes = rh.feedbackNotes
                            )
                        )
                    }
                }
            }

            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun completePlannedMeal(
        meal: PlannedMeal,
        isCompleted: Boolean,
        adjustmentFeedback: String?,
        idToken: String?
    ) {
        if (!idToken.isNullOrBlank()) {
            val synced = backendApi.completePlannedMeal(
                idToken = idToken,
                dayOfWeek = meal.dayOfWeek,
                mealType = meal.mealType.name,
                isCompleted = isCompleted,
                adjustmentFeedback = adjustmentFeedback,
            )
            if (!synced) throw IllegalStateException("Could not sync meal completion to your account.")
        }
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

    suspend fun customizeMealWithFeedback(
        meal: PlannedMeal,
        userFeedback: String,
        idToken: String
    ): PlannedMeal {
        val updatedDto = backendApi.customizeMeal(
            idToken = idToken,
            dayOfWeek = meal.dayOfWeek,
            mealType = meal.mealType.name,
            feedback = userFeedback,
        ) ?: throw IllegalStateException("Could not customize the meal. Please check your connection and sign in again.")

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
            adjustmentFeedback = updatedDto.adjustmentFeedback,
        )
        database.plannedMealDao().updateMeal(updatedMeal)
        return updatedMeal
    }

    suspend fun toggleGroceryPurchased(item: GroceryItem, isPurchased: Boolean, idToken: String?) {
        if (!idToken.isNullOrBlank()) {
            val synced = backendApi.updateCurrentGrocery(
                idToken,
                com.fiber.mymeals.data.remote.BackendGroceryMutation(
                    name = item.name,
                    category = item.category,
                    isPurchased = isPurchased,
                )
            )
            if (!synced) throw IllegalStateException("Could not sync grocery update to your account.")
        }
        database.groceryDao().updateItemPurchased(item.id, isPurchased)
    }

    suspend fun addCustomGroceryItem(planId: Long, name: String, category: String, idToken: String?) {
        if (!idToken.isNullOrBlank()) {
            val remote = backendApi.addCurrentGrocery(idToken, name, category)
                ?: throw IllegalStateException("Could not add grocery item to your account.")
            database.groceryDao().insertSingleItem(
                GroceryItem(
                    weeklyPlanId = planId,
                    name = remote.name,
                    quantity = remote.quantity,
                    category = remote.category,
                    isPurchased = remote.isPurchased,
                )
            )
            return
        }
        database.groceryDao().insertSingleItem(
            GroceryItem(
                weeklyPlanId = planId,
                name = name,
                category = category
            )
        )
    }

    suspend fun logMeal(meal: MealRecord, idToken: String?): Long {
        if (!idToken.isNullOrBlank()) {
            val synced = backendApi.createMealLog(
                idToken,
                com.fiber.mymeals.data.remote.BackendMealLogMutation(
                    title = meal.title,
                    description = meal.description,
                    source = meal.source.name,
                    restaurantName = meal.restaurantName,
                    ingredients = meal.ingredients,
                    adjustments = meal.adjustments,
                    calories = meal.calories,
                    sugarGrams = meal.sugarGrams,
                )
            )
            if (!synced) throw IllegalStateException("Could not sync meal log to your account.")
        }
        return database.mealRecordDao().insertMeal(meal)
    }

    suspend fun logHealthResponse(healthLog: HealthLog, idToken: String?): Long {
        if (!idToken.isNullOrBlank()) {
            val synced = backendApi.createHealthLog(
                idToken,
                com.fiber.mymeals.data.remote.BackendHealthLogMutation(
                    mealTitle = healthLog.mealTitle,
                    energyLevel = healthLog.energyLevel,
                    digestionStatus = healthLog.digestionStatus,
                    bloodSugarStatus = healthLog.bloodSugarStatus,
                    bloodSugarValue = healthLog.bloodSugarValue,
                    weight = healthLog.weight,
                    symptoms = healthLog.symptoms,
                    feedbackNotes = healthLog.feedbackNotes,
                )
            )
            if (!synced) throw IllegalStateException("Could not sync health log to your account.")
        }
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
            val token = database.profileDao().getProfileSync()?.lastIdToken ?: return
            val detected = backendApi.analyzeAllergyFeedback(
                token,
                paired.map { (meal, log) ->
                    com.fiber.mymeals.data.remote.BackendAllergyEvent(
                        mealTitle = meal.title,
                        ingredients = meal.ingredients,
                        adjustments = meal.adjustments,
                        symptoms = log.symptoms,
                        digestionStatus = log.digestionStatus,
                        bloodSugarStatus = log.bloodSugarStatus,
                        notes = log.feedbackNotes,
                    )
                }
            ) ?: return
            for (d in detected) {
                val alreadyExists = existingAllergies.any { it.allergen.equals(d.allergen, ignoreCase = true) }
                if (!alreadyExists) {
                    database.allergyDao().insertAllergen(
                        AllergyIntoleranceRecord(
                            allergen = d.allergen,
                            severity = d.severity,
                            detectedReason = d.detectedReason,
                            isActive = true
                        )
                    )
                }
            }
        }
    }

    suspend fun confirmAllergy(id: Long, idToken: String?) {
        val allergy = database.allergyDao().getAllAllergensSync().firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("Allergy not found")
        if (!idToken.isNullOrBlank() && !backendApi.updateAllergy(idToken, allergy.allergen, severity = "CONFIRMED")) {
            throw IllegalStateException("Could not confirm allergy in your account.")
        }
        database.allergyDao().confirmAllergen(id)
    }

    suspend fun dismissAllergy(id: Long, idToken: String?) {
        val allergy = database.allergyDao().getAllAllergensSync().firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("Allergy not found")
        if (!idToken.isNullOrBlank() && !backendApi.updateAllergy(idToken, allergy.allergen, isActive = false)) {
            throw IllegalStateException("Could not dismiss allergy in your account.")
        }
        database.allergyDao().deactivateAllergen(id)
    }

    suspend fun addManualAllergy(allergen: String, notes: String, idToken: String?) {
        if (!idToken.isNullOrBlank()) {
            val created = backendApi.createAllergy(idToken, allergen, "CONFIRMED", notes)
                ?: throw IllegalStateException("Could not add allergy to your account.")
            database.allergyDao().insertAllergen(
                AllergyIntoleranceRecord(
                    allergen = created.allergen,
                    severity = created.severity,
                    detectedReason = created.detectedReason,
                    isActive = created.isActive,
                    detectedTimestamp = created.detectedTimestamp,
                )
            )
            return
        }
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
