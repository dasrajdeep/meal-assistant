package com.fiber.mymeals.data.repository

import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.model.*
import com.fiber.mymeals.data.remote.BackendApiService
import com.fiber.mymeals.util.DateUtils
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MealRepository(
    private val database: MealDatabase,
    private val backendApi: BackendApiService = BackendApiService()
) {
    companion object {
        internal val groceryMutex = Mutex()
    }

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
    ): WeeklyPlan = groceryMutex.withLock {
        val currentSaturday = DateUtils.getStartOfCurrentWeekSaturday()

        // Remote database is the primary source of truth: fetch the active plan from backend first
        if (!forceRegenerate) {
            val remoteCurrent = backendApi.fetchCurrentPlan(idToken)
            if (remoteCurrent != null) {
                return@withLock cacheRemotePlan(remoteCurrent)
            }
            throw IllegalStateException("Could not load your grocery list. Check your connection or build a list when you're ready.")
        }

        // The backend returns this week's plan if it exists, otherwise builds a new grocery list.
        val remotePlan = backendApi.generateCurrentPlan(idToken, forceRegenerate, currentSaturday)
            ?: run {
            throw IllegalStateException("Could not build or load your grocery list. Check your connection and sign in again.")
        }
        cacheRemotePlan(remotePlan, replaceActivePlan = true)
    }

    suspend fun planMealsFromGroceryList(idToken: String): WeeklyPlan =
        groceryMutex.withLock { cacheRemotePlan(backendApi.planMealsFromGroceries(idToken)) }

    private suspend fun archiveCachedHistory(plan: WeeklyPlan) {
        val meals = database.plannedMealDao().getMealsForPlanSync(plan.id)
        val localGroceries = database.groceryDao().getItemsForPlanSync(plan.id).filter { it.serverId == null }
        if (meals.isEmpty() && localGroceries.isEmpty()) return
        val archiveId = database.weeklyPlanDao().insertPlan(plan.copy(id = 0, isActive = false))
        database.plannedMealDao().insertMeals(meals.map { it.copy(id = 0, weeklyPlanId = archiveId) })
        database.groceryDao().insertItems(localGroceries.map { it.copy(id = 0, weeklyPlanId = archiveId) })
    }

    suspend fun removeGroceryItem(item: GroceryItem, idToken: String?) = groceryMutex.withLock {
        val token = idToken?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("Connect to remove grocery items.")
        val current = currentGroceryItem(item)
        val serverId = checkNotNull(current.serverId)
        backendApi.deleteGrocery(token, serverId)
        database.groceryDao().deleteItem(current)
    }

    suspend fun clearCheckedGroceries(idToken: String?) = groceryMutex.withLock {
        val token = idToken?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("Connect to clear checked items.")
        val plan = database.weeklyPlanDao().getActivePlanSync() ?: throw IllegalStateException("No active grocery list found.")
        val removedIds = backendApi.clearCheckedGroceries(token).removedIds
        if (removedIds.isNotEmpty()) database.groceryDao().deleteItemsByServerIds(plan.id, removedIds)
    }

    private suspend fun currentGroceryItem(item: GroceryItem): GroceryItem {
        val serverId = item.serverId ?: throw IllegalStateException("Refresh the grocery list before changing this item.")
        val activePlan = database.weeklyPlanDao().getActivePlanSync()
        if (activePlan?.id != item.weeklyPlanId) throw IllegalStateException("The grocery list changed. Refresh and retry.")
        return database.groceryDao().getItemByServerId(activePlan.id, serverId)
            ?: throw IllegalStateException("The grocery item changed. Refresh and retry.")
    }

    suspend fun fetchAndCacheCurrentPlan(idToken: String): WeeklyPlan? = groceryMutex.withLock {
        backendApi.fetchCurrentPlan(idToken)?.let { cacheRemotePlan(it) }
    }

    suspend fun fetchInventoryBudget(idToken: String) = groceryMutex.withLock {
        backendApi.fetchInventoryBudget(idToken)
    }

    private suspend fun cacheRemotePlan(
        remotePlan: com.fiber.mymeals.data.remote.BackendWeeklyPlanDto,
        replaceActivePlan: Boolean = false
    ): WeeklyPlan {
        var cachedPlan: WeeklyPlan? = null
        database.withTransaction {
            val planDao = database.weeklyPlanDao()
            val previousPlan = planDao.getActivePlanSync()?.takeIf {
                !replaceActivePlan && it.weekStartDate == remotePlan.weekStartDate
            }
            if (previousPlan != null) {
                val localMeals = database.plannedMealDao().getMealsForPlanSync(previousPlan.id)
                val localGroceries = database.groceryDao().getItemsForPlanSync(previousPlan.id)
                val changedMeals = localMeals.size != remotePlan.meals.size || localMeals.any { local ->
                    remotePlan.meals.none { remote ->
                        local.dayOfWeek == remote.dayOfWeek && local.mealType.name == remote.mealType.uppercase() &&
                            local.title == remote.title && local.description == remote.description &&
                            local.ingredients == remote.ingredients && local.instructions == remote.instructions &&
                            local.adjustmentFeedback == remote.adjustmentFeedback && local.isCompleted == remote.isCompleted
                    }
                }
                if (changedMeals || localGroceries.any { it.serverId == null }) archiveCachedHistory(previousPlan)
            }
            val planId = if (previousPlan != null) {
                planDao.updatePlan(
                    previousPlan.copy(
                        summary = remotePlan.summary,
                        isActive = true,
                        stage = remotePlan.stage
                    )
                )
                previousPlan.id
            } else {
                planDao.insertPlan(
                    WeeklyPlan(
                        weekStartDate = remotePlan.weekStartDate,
                        summary = remotePlan.summary,
                        isActive = true,
                        stage = remotePlan.stage
                    )
                )
            }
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
                    isPurchased = grocery.isPurchased,
                    serverId = grocery.id,
                    isManual = grocery.isManual
                )
            })
            cachedPlan = WeeklyPlan(
                id = planId,
                weekStartDate = remotePlan.weekStartDate,
                summary = remotePlan.summary,
                isActive = true,
                stage = remotePlan.stage
            )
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
                        maxGroceryItems = remotePrefs.maxGroceryItems,
                        updatedAt = remoteTs
                    )
                    database.profileDao().saveProfile(synced)
                } else {
                    backendApi.syncPreferences(idToken, localProfile)
                }
            }

            // 2. Sync active weekly plan from server (remote is source of truth)
            fetchAndCacheCurrentPlan(idToken)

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
                                sugarGrams = rm.sugarGrams,
                                mealType = rm.mealType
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

            // 4. Sync Allergies from backend (including allergens added on Web UI)
            val remoteAllergies = backendApi.fetchAllergies(idToken)
            if (remoteAllergies != null) {
                val existingLocal = database.allergyDao().getAllAllergensSync()
                val existingMap = existingLocal.associateBy { it.allergen.lowercase() }

                for (ra in remoteAllergies) {
                    val localMatch = existingMap[ra.allergen.lowercase()]
                    if (localMatch == null) {
                        database.allergyDao().insertAllergen(
                            AllergyIntoleranceRecord(
                                allergen = ra.allergen,
                                severity = ra.severity,
                                detectedReason = ra.detectedReason,
                                isActive = ra.isActive,
                                detectedTimestamp = if (ra.detectedTimestamp > 0) ra.detectedTimestamp else System.currentTimeMillis()
                            )
                        )
                    } else if (localMatch.isActive != ra.isActive || localMatch.severity != ra.severity) {
                        // Update state to match backend
                        if (ra.isActive) {
                            if (ra.severity == "CONFIRMED") {
                                database.allergyDao().confirmAllergen(localMatch.id)
                            }
                        } else {
                            database.allergyDao().deactivateAllergen(localMatch.id)
                        }
                    }
                }
            }

            true
        } catch (cancelled: CancellationException) {
            throw cancelled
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

    suspend fun toggleGroceryPurchased(item: GroceryItem, request: com.fiber.mymeals.data.remote.PurchaseRequest, idToken: String?): com.fiber.mymeals.data.remote.PurchaseResult = groceryMutex.withLock {
        val token = idToken?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("Sign in and connect to update your pantry.")
        val current = currentGroceryItem(item)
        val serverId = checkNotNull(current.serverId)
        val result = backendApi.purchaseGrocery(token, serverId, request)
        if (result is com.fiber.mymeals.data.remote.PurchaseResult.Success) {
            database.groceryDao().updateItemPurchased(current.id, result.item.isPurchased)
            val remote = backendApi.fetchCurrentPlan(token)
            if (remote != null) cacheRemotePlan(remote)
        }
        result
    }

    suspend fun addCustomGroceryItem(planId: Long?, name: String, category: String, quantity: String, idToken: String?) = groceryMutex.withLock {
        if (!idToken.isNullOrBlank()) {
            val activePlan = database.weeklyPlanDao().getActivePlanSync()
            if (planId != null && activePlan?.id != planId) {
                throw IllegalStateException("The grocery list changed. Refresh and retry.")
            }
            val remote = backendApi.addCurrentGrocery(idToken, name, category, quantity)
                ?: throw IllegalStateException("Could not add grocery item to your account.")
            if (activePlan == null) {
                val remotePlan = backendApi.fetchCurrentPlan(idToken)
                    ?: throw IllegalStateException("Could not load your grocery list.")
                cacheRemotePlan(remotePlan)
                return@withLock
            }
            database.groceryDao().insertSingleItem(
                GroceryItem(
                    weeklyPlanId = activePlan.id,
                    name = remote.name,
                    quantity = remote.quantity,
                    category = remote.category,
                    isPurchased = remote.isPurchased,
                    serverId = remote.id,
                    isManual = true,
                )
            )
            return@withLock
        }
        throw IllegalStateException("Connect to add grocery items to your account.")
    }

    suspend fun updateGroceryQuantity(item: GroceryItem, quantity: String, idToken: String?) = groceryMutex.withLock {
        val token = idToken?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("Connect to update grocery items.")
        val current = currentGroceryItem(item)
        val serverId = checkNotNull(current.serverId)
        backendApi.updateGroceryQuantity(token, serverId, quantity)
        database.groceryDao().updateItemQuantity(current.id, quantity)
    }

    suspend fun logMeal(meal: MealRecord, idToken: String?): Long {
        if (!idToken.isNullOrBlank()) {
            val synced = backendApi.createMealLog(
                idToken,
                com.fiber.mymeals.data.remote.BackendMealLogMutation(
                    title = meal.title,
                    description = meal.description,
                    source = meal.source.name,
                    mealType = meal.mealType,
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
