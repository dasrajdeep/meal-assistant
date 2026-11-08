package com.fiber.mymeals.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.model.*
import com.fiber.mymeals.data.repository.MealRepository
import com.fiber.mymeals.data.remote.BackendApiService
import com.fiber.mymeals.data.remote.PersonaDto
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class MealHealthViewModel(application: Application) : AndroidViewModel(application) {
    private val db = MealDatabase.getDatabase(application)
    private val repository = MealRepository(db)

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()
    private val _isLogging = MutableStateFlow(false)
    val isLogging = _isLogging.asStateFlow()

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
    private val _persona = MutableStateFlow<PersonaDto?>(null)
    val persona = _persona.asStateFlow()
    private val _personaError = MutableStateFlow<String?>(null)
    val personaError = _personaError.asStateFlow()
    private val _personaLoading = MutableStateFlow(false)
    val personaLoading = _personaLoading.asStateFlow()
    private val _profileMessage = MutableStateFlow<String?>(null)
    val profileMessage = _profileMessage.asStateFlow()
    private var personaRequestId = 0

    fun clearPersona() {
        personaRequestId++
        _persona.value = null
        _personaError.value = null
        _personaLoading.value = false
    }

    fun refreshPersona(token: String?) {
        clearPersona()
        if (token.isNullOrBlank()) {
            _personaError.value = "Sign in to view your persona."
            return
        }
        val requestId = personaRequestId
        viewModelScope.launch {
            _personaLoading.value = true
            try {
                val response = BackendApiService().persona(token)
                if (requestId == personaRequestId) _persona.value = response
            } catch (error: Exception) {
                if (requestId == personaRequestId) _personaError.value = error.localizedMessage ?: "Persona unavailable."
            } finally {
                if (requestId == personaRequestId) _personaLoading.value = false
            }
        }
    }

    fun updatePersona(token: String?, feedback: String? = null, onSuccess: () -> Unit = {}) {
        if (token.isNullOrBlank()) {
            _personaError.value = "Sign in to update your persona."
            return
        }
        if (_personaLoading.value) return
        val requestId = personaRequestId
        viewModelScope.launch {
            _personaLoading.value = true
            _personaError.value = null
            try {
                val api = BackendApiService()
                val response = if (feedback == null) api.retryPersona(token) else api.personaFeedback(token, feedback)
                if (requestId == personaRequestId) {
                    _persona.value = response
                    onSuccess()
                }
            } catch (error: Exception) {
                if (requestId == personaRequestId) _personaError.value = error.localizedMessage ?: "Could not update persona."
            } finally {
                if (requestId == personaRequestId) _personaLoading.value = false
            }
        }
    }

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
        sugarGrams: Float?,
        mealType: String? = null,
        onSuccess: () -> Unit = {}
    ) {
        if (_isLogging.value) return
        viewModelScope.launch {
            _isLogging.value = true
            _errorMessage.value = null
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
                        sugarGrams = sugarGrams,
                        mealType = mealType
                    ),
                    profile?.lastIdToken
                )
                _errorMessage.value = null
                onSuccess()
            } catch (e: Exception) {
                _errorMessage.value = e.localizedMessage ?: "Could not log meal."
            } finally {
                _isLogging.value = false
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
        venueSearchArea: String,
        maxGroceryItems: Int?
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
                maxGroceryItems = maxGroceryItems,
                updatedAt = now
            )
            repository.updateProfile(updated)

            val idToken = updated.lastIdToken
            _profileMessage.value = null
            if (idToken.isNullOrBlank() || !BackendApiService().syncPreferences(idToken, updated)) {
                _profileMessage.value = "Saved locally, but food details could not sync. Connect and save again."
                clearPersona()
            } else {
                _profileMessage.value = "Food details saved."
                refreshPersona(idToken)
            }
        }
    }
}
