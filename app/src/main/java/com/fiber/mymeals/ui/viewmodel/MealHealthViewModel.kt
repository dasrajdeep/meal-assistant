package com.fiber.mymeals.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.model.*
import com.fiber.mymeals.data.repository.MealRepository
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class MealHealthViewModel(application: Application) : AndroidViewModel(application) {
    private val db = MealDatabase.getDatabase(application)
    private val repository = MealRepository(db)

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val meals: StateFlow<List<MealRecord>> = repository.allMealRecords
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val healthLogs: StateFlow<List<HealthLog>> = repository.allHealthLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allergies: StateFlow<List<AllergyIntoleranceRecord>> = repository.activeAllergies
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val profile: StateFlow<UserProfile?> = repository.userProfile
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    init {
        refresh()
    }

    fun refresh(idToken: String? = null) {
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val user = repository.getProfileSync()
                val token = idToken ?: user?.lastIdToken ?: user?.email
                if (!token.isNullOrBlank()) {
                    repository.syncWithBackend(token)
                }
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun logCustomMeal(
        title: String,
        description: String,
        source: MealSource,
        restaurantName: String?,
        ingredients: List<String>,
        adjustments: String?,
        calories: Int?,
        sugarGrams: Float?
    ) {
        viewModelScope.launch {
            try {
                val profile = repository.getProfileSync()
                repository.logMeal(
                    MealRecord(
                        title = title,
                        description = description,
                        source = source,
                        restaurantName = restaurantName,
                        ingredients = ingredients,
                        adjustments = adjustments,
                        calories = calories,
                        sugarGrams = sugarGrams
                    ),
                    profile?.lastIdToken
                )
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not log meal."
            }
        }
    }

    fun logHealthResponse(
        mealRecordId: Long?,
        mealTitle: String?,
        energyLevel: Int,
        digestionStatus: String,
        bloodSugarStatus: String?,
        bloodSugarValue: Float?,
        weight: Float?,
        symptoms: List<String>,
        feedbackNotes: String
    ) {
        viewModelScope.launch {
            try {
                val profile = repository.getProfileSync()
                repository.logHealthResponse(
                    HealthLog(
                        mealRecordId = mealRecordId,
                        mealTitle = mealTitle,
                        energyLevel = energyLevel,
                        digestionStatus = digestionStatus,
                        bloodSugarStatus = bloodSugarStatus,
                        bloodSugarValue = bloodSugarValue,
                        weight = weight,
                        symptoms = symptoms,
                        feedbackNotes = feedbackNotes
                    ),
                    profile?.lastIdToken
                )
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not save health check-in."
            }
        }
    }

    fun confirmAllergy(id: Long) {
        viewModelScope.launch {
            try {
                val token = repository.getProfileSync()?.lastIdToken
                repository.confirmAllergy(id, token)
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not confirm allergy."
            }
        }
    }

    fun dismissAllergy(id: Long) {
        viewModelScope.launch {
            try {
                val token = repository.getProfileSync()?.lastIdToken
                repository.dismissAllergy(id, token)
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not update allergy."
            }
        }
    }

    fun addManualAllergy(allergen: String, notes: String) {
        viewModelScope.launch {
            try {
                val token = repository.getProfileSync()?.lastIdToken
                repository.addManualAllergy(allergen, notes, token)
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not add allergy."
            }
        }
    }

    fun updateProfile(
        primaryGoal: String,
        nativeCuisine: String,
        stapleFoods: String,
        breakfastPreferences: String,
        typicalIngredients: String,
        preferredRecipeSources: String,
        customNotes: String,
        dailyCalories: Int?,
        venueSearchArea: String
    ) {
        viewModelScope.launch {
            val current = repository.getProfileSync() ?: UserProfile()
            val now = System.currentTimeMillis()
            val updated = current.copy(
                primaryGoal = primaryGoal,
                nativeCuisine = nativeCuisine,
                stapleFoods = stapleFoods,
                breakfastPreferences = breakfastPreferences,
                typicalIngredients = typicalIngredients,
                preferredRecipeSources = preferredRecipeSources,
                customNotes = customNotes,
                dailyCalorieTarget = dailyCalories,
                venueSearchArea = venueSearchArea.trim(),
                updatedAt = now
            )
            repository.updateProfile(updated)

            // Live-first write to remote database
            val idToken = updated.lastIdToken
            if (!idToken.isNullOrBlank()) {
                val backendService = com.fiber.mymeals.data.remote.BackendApiService()
                backendService.syncPreferences(idToken, updated)
            }
        }
    }
}
