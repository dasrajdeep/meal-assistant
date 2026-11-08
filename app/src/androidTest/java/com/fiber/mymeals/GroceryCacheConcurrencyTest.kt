package com.fiber.mymeals

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.model.GroceryItem
import com.fiber.mymeals.data.model.MealType
import com.fiber.mymeals.data.model.PlannedMeal
import com.fiber.mymeals.data.model.WeeklyPlan
import com.fiber.mymeals.data.remote.BackendApiService
import com.fiber.mymeals.data.remote.BackendGroceryDto
import com.fiber.mymeals.data.remote.BackendWeeklyPlanDto
import com.fiber.mymeals.data.repository.MealRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GroceryCacheConcurrencyTest {
    @Test
    fun snapshotDoesNotOverwriteSameDateArchive() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, MealDatabase::class.java).build()
        try {
            withTimeout(10_000) {
                val archiveId = database.weeklyPlanDao().insertPlan(WeeklyPlan(weekStartDate = 100, summary = "Archive", isActive = false))
                database.groceryDao().insertSingleItem(GroceryItem(weeklyPlanId = archiveId, name = "Archived item"))
                database.weeklyPlanDao().insertPlan(WeeklyPlan(weekStartDate = 200, summary = "Current"))
                val api = object : BackendApiService() {
                    override suspend fun fetchCurrentPlan(idToken: String) = BackendWeeklyPlanDto(weekStartDate = 100, summary = "Remote")
                }
                val result = MealRepository(database, api).fetchAndCacheCurrentPlan("token")!!
                assertNotEquals(archiveId, result.id)
                val archive = database.weeklyPlanDao().getAllPlans().single { it.id == archiveId }
                assertFalse(archive.isActive)
                assertEquals("Archive", archive.summary)
                assertEquals("Archived item", database.groceryDao().getItemsForPlanSync(archiveId).single().name)
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun queuedEditUsesRefreshedRowAndPreservesHistory() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, MealDatabase::class.java).build()
        try {
            withTimeout(10_000) {
                val planId = database.weeklyPlanDao().insertPlan(WeeklyPlan(weekStartDate = 100, summary = "Local"))
                val itemId = database.groceryDao().insertSingleItem(GroceryItem(weeklyPlanId = planId, name = "Rice", quantity = "1", serverId = 42))
                database.groceryDao().insertSingleItem(GroceryItem(weeklyPlanId = planId, name = "Local", quantity = "2"))
                database.plannedMealDao().insertMeals(listOf(PlannedMeal(weeklyPlanId = planId, dayOfWeek = 0, mealType = MealType.LUNCH, title = "Old meal", description = "")))
                val oldItem = database.groceryDao().getItemsForPlanSync(planId).first { it.id == itemId }
                val fetched = CompletableDeferred<Unit>()
                val allowSnapshot = CompletableDeferred<Unit>()
                val api = object : BackendApiService() {
                    var edited = false
                    override suspend fun fetchCurrentPlan(idToken: String): BackendWeeklyPlanDto {
                        fetched.complete(Unit)
                        allowSnapshot.await()
                        return BackendWeeklyPlanDto(weekStartDate = 100, groceries = listOf(BackendGroceryDto(id = 42, name = "Rice", quantity = "1")))
                    }
                    override suspend fun updateGroceryQuantity(token: String, id: Long, quantity: String) {
                        assertEquals(42L, id)
                        edited = true
                    }
                }
                val fetchRepository = MealRepository(database, api)
                val editRepository = MealRepository(database, api)
                val fetch = async { fetchRepository.fetchAndCacheCurrentPlan("token") }
                fetched.await()
                val edit = async(start = CoroutineStart.UNDISPATCHED) { editRepository.updateGroceryQuantity(oldItem, "3", "token") }
                assertFalse(edit.isCompleted)
                assertFalse(api.edited)
                allowSnapshot.complete(Unit)
                fetch.await()
                edit.await()
                val current = database.groceryDao().getItemByServerId(planId, 42)!!
                assertNotEquals(itemId, current.id)
                assertEquals("3", current.quantity)
                val archive = database.weeklyPlanDao().getAllPlans().single { !it.isActive }
                assertEquals("Local", database.groceryDao().getItemsForPlanSync(archive.id).single().name)
                assertEquals("Old meal", database.plannedMealDao().getMealsForPlanSync(archive.id).single().title)
            }
        } finally {
            database.close()
        }
    }
}