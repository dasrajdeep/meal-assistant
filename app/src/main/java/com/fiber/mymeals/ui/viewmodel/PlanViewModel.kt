package com.fiber.mymeals.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.model.*
import com.fiber.mymeals.data.repository.MealRepository
import com.fiber.mymeals.util.DateUtils
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class PlanViewModel(application: Application) : AndroidViewModel(application) {
    private val db = MealDatabase.getDatabase(application)
    private val repository = MealRepository(db)

    val activePlan: StateFlow<WeeklyPlan?> = repository.activeWeeklyPlan
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _selectedDayOffset = MutableStateFlow(DateUtils.getCurrentDayOffsetFromSaturday())
    val selectedDayOffset: StateFlow<Int> = _selectedDayOffset.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _customizingMealId = MutableStateFlow<Long?>(null)
    val customizingMealId: StateFlow<Long?> = _customizingMealId.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    // Planned meals for currently active plan
    val plannedMeals: StateFlow<List<PlannedMeal>> = activePlan.flatMapLatest { plan ->
        if (plan != null) repository.getPlannedMealsForWeek(plan.id) else flowOf(emptyList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Grocery items for currently active plan
    val groceryItems: StateFlow<List<GroceryItem>> = activePlan.flatMapLatest { plan ->
        if (plan != null) repository.getGroceryItemsForWeek(plan.id) else flowOf(emptyList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        checkAndLoadPlan()
    }

    fun selectDay(offset: Int) {
        _selectedDayOffset.value = offset.coerceIn(0, 6)
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun checkAndLoadPlan(forceRegenerate: Boolean = false) {
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            try {
                repository.checkOrGenerateCurrentWeekPlan(forceRegenerate)
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Failed to generate weekly plan"
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun toggleMealCompletion(meal: PlannedMeal, isCompleted: Boolean, adjustmentFeedback: String?) {
        viewModelScope.launch {
            repository.completePlannedMeal(meal, isCompleted, adjustmentFeedback)
        }
    }

    fun customizeMeal(meal: PlannedMeal, userFeedback: String, onFinished: (PlannedMeal?) -> Unit = {}) {
        viewModelScope.launch {
            _customizingMealId.value = meal.id
            _errorMessage.value = null
            try {
                val updated = repository.customizeMealWithFeedback(meal, userFeedback)
                onFinished(updated)
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Failed to customize meal"
                onFinished(null)
            } finally {
                _customizingMealId.value = null
            }
        }
    }

    fun toggleGroceryItem(itemId: Long, isPurchased: Boolean) {
        viewModelScope.launch {
            repository.toggleGroceryPurchased(itemId, isPurchased)
        }
    }

    fun addCustomGrocery(name: String, category: String) {
        val plan = activePlan.value ?: return
        viewModelScope.launch {
            repository.addCustomGroceryItem(plan.id, name, category)
        }
    }
}
