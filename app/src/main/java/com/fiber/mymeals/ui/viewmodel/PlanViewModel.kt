package com.fiber.mymeals.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.model.*
import com.fiber.mymeals.data.repository.MealRepository
import com.fiber.mymeals.data.remote.BackendApiService
import com.fiber.mymeals.data.remote.BackendEatingOutVenueDto
import com.fiber.mymeals.data.remote.BackendInventoryBudgetDto
import com.fiber.mymeals.data.remote.PurchaseConflict
import com.fiber.mymeals.data.remote.PurchaseRequest
import com.fiber.mymeals.data.remote.PurchaseResult
import com.fiber.mymeals.data.remote.MealIdeaDto
import com.fiber.mymeals.data.remote.MealIdeaRequest
import com.fiber.mymeals.util.DateUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class PlanViewModel(application: Application) : AndroidViewModel(application) {
    private val db = MealDatabase.getDatabase(application)
    private val repository = MealRepository(db)

    val activePlan: StateFlow<WeeklyPlan?> = repository.activeWeeklyPlan
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val budgetGuard = InventoryBudgetRequestGuard()
    private val _inventoryBudget = MutableStateFlow<BackendInventoryBudgetDto?>(null)
    val inventoryBudget: StateFlow<BackendInventoryBudgetDto?> = _inventoryBudget.asStateFlow()
    private val _inventoryBudgetError = MutableStateFlow<String?>(null)
    val inventoryBudgetError: StateFlow<String?> = _inventoryBudgetError.asStateFlow()

    private val _selectedDayOffset = MutableStateFlow(DateUtils.getCurrentDayOffsetFromSaturday())
    val selectedDayOffset: StateFlow<Int> = _selectedDayOffset.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _loadingProgressMessage = MutableStateFlow("Preparing weekly plan...")
    val loadingProgressMessage: StateFlow<String> = _loadingProgressMessage.asStateFlow()

    private val _customizingMealId = MutableStateFlow<Long?>(null)
    val customizingMealId: StateFlow<Long?> = _customizingMealId.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()
    private var googleIdToken: String? = null
    private val _purchaseConflict = MutableStateFlow<Pair<GroceryItem, PurchaseConflict>?>(null)
    val purchaseConflict = _purchaseConflict.asStateFlow()
    private val _purchaseRevision = MutableStateFlow(0)
    val purchaseRevision = _purchaseRevision.asStateFlow()
    private val _idea = MutableStateFlow<MealIdeaDto?>(null)
    val idea = _idea.asStateFlow()
    private val _ideaLoading = MutableStateFlow(false)
    val ideaLoading = _ideaLoading.asStateFlow()

    fun generateIdea(mealType: String, request: String) {
        if (_ideaLoading.value) return
        viewModelScope.launch {
            _ideaLoading.value = true
            _errorMessage.value = null
            _idea.value = null
            try {
                val token = googleIdToken ?: db.profileDao().getProfileSync()?.lastIdToken
                    ?: throw IllegalStateException("Sign in to request a meal idea.")
                _idea.value = BackendApiService().mealIdea(token, MealIdeaRequest(mealType, request.trim().ifBlank { null }))
            } catch (error: Exception) {
                _errorMessage.value = error.localizedMessage ?: "Could not generate an idea."
            } finally {
                _ideaLoading.value = false
            }
        }
    }
    private val _eatingOutResults = MutableStateFlow<Map<String, List<BackendEatingOutVenueDto>>>(emptyMap())
    val eatingOutResults: StateFlow<Map<String, List<BackendEatingOutVenueDto>>> = _eatingOutResults.asStateFlow()
    private val _searchingEatingOut = MutableStateFlow<Set<String>>(emptySet())
    val searchingEatingOut: StateFlow<Set<String>> = _searchingEatingOut.asStateFlow()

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

    fun findEatingOutAlternatives(meal: PlannedMeal) {
        val token = googleIdToken ?: return setError("Sign in with Google to find nearby restaurants.")
        val key = eatingOutKey(meal)
        viewModelScope.launch {
            _errorMessage.value = null
            _searchingEatingOut.value = _searchingEatingOut.value + key
            try {
                val response = BackendApiService().findEatingOutAlternatives(
                    idToken = token,
                    dayOfWeek = meal.dayOfWeek,
                    mealType = meal.mealType.name,
                ) ?: throw IllegalStateException("Could not find nearby alternatives. Check your search area and connection.")
                _eatingOutResults.value = _eatingOutResults.value + (key to response.venues)
            } catch (error: Exception) {
                _errorMessage.value = error.localizedMessage ?: "Could not find nearby alternatives."
            } finally {
                _searchingEatingOut.value = _searchingEatingOut.value - key
            }
        }
    }

    fun eatingOutKey(meal: PlannedMeal): String = "${meal.dayOfWeek}:${meal.mealType.name}"

    private fun setError(message: String) {
        _errorMessage.value = message
    }

    fun updateGoogleIdToken(idToken: String?) {
        if (googleIdToken != idToken) {
            budgetGuard.setAccount(idToken)
            _inventoryBudget.value = null
            _inventoryBudgetError.value = null
        }
        googleIdToken = idToken
        if (!idToken.isNullOrBlank()) {
            checkAndLoadPlan()
            refreshInventoryBudget()
        }
    }

    private fun invalidateInventoryBudget() {
        budgetGuard.invalidate()
        _inventoryBudget.value = null
        _inventoryBudgetError.value = null
    }

    private fun refreshInventoryBudget() {
        val token = googleIdToken?.takeIf { it.isNotBlank() } ?: return
        val revision = budgetGuard.begin(token) ?: return
        _inventoryBudget.value = null
        _inventoryBudgetError.value = null
        viewModelScope.launch {
            try {
                val budget = repository.fetchInventoryBudget(token)
                if (budgetGuard.isCurrent(token, revision)) _inventoryBudget.value = budget
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (budgetGuard.isCurrent(token, revision)) {
                    _inventoryBudgetError.value = error.localizedMessage ?: "Could not load inventory budget."
                }
            }
        }
    }

    fun refresh() {
        refreshInventoryBudget()
        viewModelScope.launch {
            val token = googleIdToken ?: db.profileDao().getProfileSync()?.lastIdToken
            if (!token.isNullOrBlank()) {
                try {
                    repository.generateCurrentWeekPlanFromBackend(token, false)
                    _errorMessage.value = null
                } catch (error: Exception) {
                    _errorMessage.value = error.localizedMessage ?: "Could not refresh the grocery list."
                }
            }
        }
    }

    /** Called when the app returns to the foreground so a week rollover while open regenerates the plan. */
    fun refreshIfNewWeek() {
        if (_isLoading.value) return
        viewModelScope.launch {
            val plan = repository.activeWeeklyPlan.firstOrNull()
            if (plan == null || DateUtils.getPlanDayOffsetForToday(plan.weekStartDate, System.currentTimeMillis()) >= 7) {
                checkAndLoadPlan()
            } else {
                refresh()
            }
        }
    }

    fun checkAndLoadPlan(forceRegenerate: Boolean = false, onSuccess: () -> Unit = {}) {
        if (_isLoading.value) return
        invalidateInventoryBudget()
        viewModelScope.launch {
            _loadingProgressMessage.value = if (forceRegenerate) "Building your grocery list..." else "Loading your grocery list..."
            val profile = db.profileDao().getProfileSync()
            val token = googleIdToken ?: profile?.lastIdToken

            val currentPlan = repository.activeWeeklyPlan.firstOrNull()
            val isStale = currentPlan != null &&
                DateUtils.getPlanDayOffsetForToday(currentPlan.weekStartDate, System.currentTimeMillis()) >= 7

            if (currentPlan == null || forceRegenerate || isStale) {
                _isLoading.value = true
                _errorMessage.value = null
            }

            try {
                if (!token.isNullOrBlank()) {
                    repository.generateCurrentWeekPlanFromBackend(token, forceRegenerate)
                    onSuccess()
                } else {
                    if (currentPlan == null || isStale) {
                        _errorMessage.value = "Sign in with Google to load or generate your shared meal plan."
                    }
                }
            } catch (e: Exception) {
                if (currentPlan == null || forceRegenerate || isStale) {
                    _errorMessage.value = e.localizedMessage ?: "Failed to generate weekly plan"
                }
            } finally {
                _isLoading.value = false
                refreshInventoryBudget()
            }
        }
    }

    fun planMealsFromList(onSuccess: () -> Unit = {}) {
        if (_isLoading.value) return
        invalidateInventoryBudget()
        viewModelScope.launch {
            val token = googleIdToken ?: db.profileDao().getProfileSync()?.lastIdToken
            if (token.isNullOrBlank()) {
                _errorMessage.value = "Sign in with Google to plan meals."
                refreshInventoryBudget()
                return@launch
            }
            _loadingProgressMessage.value = "Planning your meals from the grocery list..."
            _isLoading.value = true
            _errorMessage.value = null
            try {
                repository.planMealsFromGroceryList(token)
                onSuccess()
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not plan meals."
            } finally {
                _isLoading.value = false
                refreshInventoryBudget()
            }
        }
    }

    fun removeGroceryItem(item: GroceryItem) {
        invalidateInventoryBudget()
        viewModelScope.launch {
            try {
                val token = googleIdToken ?: db.profileDao().getProfileSync()?.lastIdToken
                repository.removeGroceryItem(item, token)
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not remove grocery item."
            } finally {
                refreshInventoryBudget()
            }
        }
    }

    fun clearCheckedGroceries() {
        invalidateInventoryBudget()
        viewModelScope.launch {
            try {
                _errorMessage.value = null
                val token = googleIdToken ?: db.profileDao().getProfileSync()?.lastIdToken
                repository.clearCheckedGroceries(token)
            } catch (error: Exception) {
                _errorMessage.value = error.localizedMessage ?: "Could not clear checked items."
            } finally {
                refreshInventoryBudget()
            }
        }
    }

    fun toggleMealCompletion(meal: PlannedMeal, isCompleted: Boolean, adjustmentFeedback: String?) {
        viewModelScope.launch {
            try {
                val token = googleIdToken ?: db.profileDao().getProfileSync()?.lastIdToken
                repository.completePlannedMeal(meal, isCompleted, adjustmentFeedback, token)
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not update meal completion."
            }
        }
    }

    fun customizeMeal(meal: PlannedMeal, userFeedback: String, onFinished: (PlannedMeal?) -> Unit = {}) {
        viewModelScope.launch {
            _customizingMealId.value = meal.id
            _errorMessage.value = null
            try {
                val profile = db.profileDao().getProfileSync()
                val token = googleIdToken ?: profile?.lastIdToken
                    ?: throw IllegalStateException("Sign in with Google to customize this meal.")
                val updated = repository.customizeMealWithFeedback(meal, userFeedback, token)
                onFinished(updated)
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Failed to customize meal"
                onFinished(null)
            } finally {
                _customizingMealId.value = null
            }
        }
    }

    fun dismissPurchaseConflict() { _purchaseConflict.value = null }

    fun confirmPurchase(finalQuantity: String) {
        val (item, conflict) = _purchaseConflict.value ?: return
        val pantry = conflict.pantryItem ?: return
        _purchaseConflict.value = null
        purchase(item, PurchaseRequest(true, finalQuantity, pantry.id, pantry.version, conflict.purchaseQuantity))
    }

    fun toggleGroceryItem(itemId: Long, isPurchased: Boolean) {
        val item = groceryItems.value.firstOrNull { it.id == itemId } ?: return
        purchase(item, PurchaseRequest(isPurchased))
    }

    private fun purchase(item: GroceryItem, request: PurchaseRequest) {
        invalidateInventoryBudget()
        viewModelScope.launch {
            try {
                _errorMessage.value = null
                val token = googleIdToken ?: db.profileDao().getProfileSync()?.lastIdToken
                when (val result = repository.toggleGroceryPurchased(item, request, token)) {
                    is PurchaseResult.Success -> _purchaseRevision.value++
                    is PurchaseResult.Conflict -> {
                        if (result.detail.code == "pantry_confirmation_required" && result.detail.pantryItem != null) {
                            _purchaseConflict.value = item to result.detail
                        } else {
                            _errorMessage.value = result.detail.message ?: "Pantry changed. Refresh and retry."
                        }
                    }
                }
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not update grocery item."
            } finally {
                refreshInventoryBudget()
            }
        }
    }

    fun addCustomGrocery(name: String, category: String, quantity: String = "") {
        val planId = activePlan.value?.id
        invalidateInventoryBudget()
        viewModelScope.launch {
            try {
                _errorMessage.value = null
                val token = googleIdToken ?: db.profileDao().getProfileSync()?.lastIdToken
                repository.addCustomGroceryItem(planId, name, category, quantity, token)
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not add grocery item."
            } finally {
                refreshInventoryBudget()
            }
        }
    }

    fun updateGroceryQuantity(item: GroceryItem, quantity: String) {
        viewModelScope.launch {
            try {
                val token = googleIdToken ?: db.profileDao().getProfileSync()?.lastIdToken
                repository.updateGroceryQuantity(item, quantity.trim(), token)
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not update the quantity."
            }
        }
    }
}
