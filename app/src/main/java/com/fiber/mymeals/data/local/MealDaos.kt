package com.fiber.mymeals.data.local

import androidx.room.*
import com.fiber.mymeals.data.model.*
import kotlinx.coroutines.flow.Flow

@Dao
interface WeeklyPlanDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlan(plan: WeeklyPlan): Long

    @Update
    suspend fun updatePlan(plan: WeeklyPlan)

    @Query("SELECT * FROM weekly_plans WHERE isActive = 1 ORDER BY weekStartDate DESC LIMIT 1")
    fun getActivePlan(): Flow<WeeklyPlan?>

    @Query("SELECT * FROM weekly_plans WHERE isActive = 1 ORDER BY weekStartDate DESC LIMIT 1")
    suspend fun getActivePlanSync(): WeeklyPlan?

    @Query("SELECT * FROM weekly_plans WHERE weekStartDate = :startDate ORDER BY isActive DESC, id DESC LIMIT 1")
    suspend fun getPlanForStartDate(startDate: Long): WeeklyPlan?

    @Query("UPDATE weekly_plans SET isActive = 0 WHERE id != :activeId")
    suspend fun deactivateOtherPlans(activeId: Long)

    @Query("SELECT * FROM weekly_plans ORDER BY weekStartDate DESC")
    suspend fun getAllPlans(): List<WeeklyPlan>
}

@Dao
interface PlannedMealDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMeals(meals: List<PlannedMeal>)

    @Query("SELECT * FROM planned_meals WHERE weeklyPlanId = :weeklyPlanId ORDER BY dayOfWeek ASC, id ASC")
    fun getMealsForPlan(weeklyPlanId: Long): Flow<List<PlannedMeal>>

    @Query("SELECT * FROM planned_meals WHERE weeklyPlanId = :weeklyPlanId ORDER BY dayOfWeek ASC, id ASC")
    suspend fun getMealsForPlanSync(weeklyPlanId: Long): List<PlannedMeal>

    @Query("DELETE FROM planned_meals WHERE weeklyPlanId = :weeklyPlanId AND dayOfWeek = :dayOffset")
    suspend fun deleteMealsForDay(weeklyPlanId: Long, dayOffset: Int)

    @Query("DELETE FROM planned_meals WHERE weeklyPlanId = :weeklyPlanId")
    suspend fun deleteMealsForPlan(weeklyPlanId: Long)

    @Query("UPDATE planned_meals SET isCompleted = :isCompleted, adjustmentFeedback = :adjustment, completedTimestamp = :timestamp WHERE id = :mealId")
    suspend fun updateMealCompletion(mealId: Long, isCompleted: Boolean, adjustment: String?, timestamp: Long?)

    @Update
    suspend fun updateMeal(meal: PlannedMeal)

    @Query("SELECT * FROM planned_meals WHERE isCompleted = 1 ORDER BY completedTimestamp DESC LIMIT 20")
    suspend fun getRecentlyCompletedMeals(): List<PlannedMeal>

    @Query("SELECT * FROM planned_meals WHERE adjustmentFeedback IS NOT NULL AND trim(adjustmentFeedback) != '' ORDER BY id DESC LIMIT 50")
    suspend fun getAllMealsWithFeedback(): List<PlannedMeal>
}

@Dao
interface GroceryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<GroceryItem>)

    @Query("SELECT * FROM grocery_items WHERE weeklyPlanId = :planId ORDER BY category ASC, name ASC")
    fun getItemsForPlan(planId: Long): Flow<List<GroceryItem>>

    @Query("SELECT * FROM grocery_items WHERE weeklyPlanId = :planId ORDER BY category ASC, name ASC")
    suspend fun getItemsForPlanSync(planId: Long): List<GroceryItem>

    @Query("SELECT * FROM grocery_items WHERE weeklyPlanId = :planId AND serverId = :serverId LIMIT 1")
    suspend fun getItemByServerId(planId: Long, serverId: Long): GroceryItem?

    @Query("UPDATE grocery_items SET isPurchased = :isPurchased WHERE id = :itemId")
    suspend fun updateItemPurchased(itemId: Long, isPurchased: Boolean)

    @Query("UPDATE grocery_items SET quantity = :quantity WHERE id = :itemId")
    suspend fun updateItemQuantity(itemId: Long, quantity: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSingleItem(item: GroceryItem): Long

    @Delete
    suspend fun deleteItem(item: GroceryItem)

    @Query("DELETE FROM grocery_items WHERE weeklyPlanId = :planId AND serverId IN (:serverIds)")
    suspend fun deleteItemsByServerIds(planId: Long, serverIds: List<Long>)

    @Query("DELETE FROM grocery_items WHERE weeklyPlanId = :planId")
    suspend fun clearItemsForPlan(planId: Long)
}

@Dao
interface MealRecordDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMeal(meal: MealRecord): Long

    @Query("SELECT * FROM meal_records ORDER BY timestamp DESC")
    fun getAllMeals(): Flow<List<MealRecord>>

    @Query("SELECT * FROM meal_records ORDER BY timestamp DESC LIMIT 20")
    suspend fun getRecentMeals(): List<MealRecord>

    @Query("SELECT * FROM meal_records WHERE source = 'EATEN_OUT' ORDER BY timestamp DESC LIMIT 15")
    suspend fun getRecentEatOutMeals(): List<MealRecord>

    @Query("SELECT * FROM meal_records ORDER BY timestamp DESC")
    suspend fun getAllMealsSync(): List<MealRecord>
}

@Dao
interface HealthDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: HealthLog): Long

    @Query("SELECT * FROM health_logs ORDER BY timestamp DESC")
    fun getAllLogs(): Flow<List<HealthLog>>

    @Query("SELECT * FROM health_logs ORDER BY timestamp DESC LIMIT 20")
    suspend fun getRecentLogs(): List<HealthLog>

    @Query("SELECT * FROM health_logs WHERE feedbackNotes IS NOT NULL AND trim(feedbackNotes) != '' ORDER BY timestamp DESC LIMIT 50")
    suspend fun getAllFeedbackLogs(): List<HealthLog>

    @Query("SELECT * FROM health_logs ORDER BY timestamp DESC")
    suspend fun getAllLogsSync(): List<HealthLog>
}

@Dao
interface AllergyDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllergen(item: AllergyIntoleranceRecord): Long

    @Query("SELECT * FROM allergies_intolerances WHERE isActive = 1 ORDER BY allergen ASC")
    fun getActiveAllergens(): Flow<List<AllergyIntoleranceRecord>>

    @Query("SELECT * FROM allergies_intolerances WHERE isActive = 1 ORDER BY allergen ASC")
    suspend fun getActiveAllergensSync(): List<AllergyIntoleranceRecord>

    @Query("SELECT * FROM allergies_intolerances ORDER BY detectedTimestamp DESC")
    suspend fun getAllAllergensSync(): List<AllergyIntoleranceRecord>

    @Query("UPDATE allergies_intolerances SET severity = 'CONFIRMED' WHERE id = :id")
    suspend fun confirmAllergen(id: Long)

    @Query("UPDATE allergies_intolerances SET isActive = 0 WHERE id = :id")
    suspend fun deactivateAllergen(id: Long)
}

@Dao
interface ProfileDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveProfile(profile: UserProfile)

    @Query("SELECT * FROM user_profile WHERE id = 1 LIMIT 1")
    fun getProfile(): Flow<UserProfile?>

    @Query("SELECT * FROM user_profile WHERE id = 1 LIMIT 1")
    suspend fun getProfileSync(): UserProfile?
}
