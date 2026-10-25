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

    val meals: StateFlow<List<MealRecord>> = repository.allMealRecords
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val healthLogs: StateFlow<List<HealthLog>> = repository.allHealthLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allergies: StateFlow<List<AllergyIntoleranceRecord>> = repository.activeAllergies
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val profile: StateFlow<UserProfile?> = repository.userProfile
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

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
                )
            )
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
                )
            )
        }
    }

    fun confirmAllergy(id: Long) {
        viewModelScope.launch {
            repository.confirmAllergy(id)
        }
    }

    fun dismissAllergy(id: Long) {
        viewModelScope.launch {
            repository.dismissAllergy(id)
        }
    }

    fun addManualAllergy(allergen: String, notes: String) {
        viewModelScope.launch {
            repository.addManualAllergy(allergen, notes)
        }
    }

    fun updateProfile(
        primaryGoal: String,
        nativeCuisine: String,
        stapleFoods: String,
        breakfastPreferences: String,
        typicalIngredients: String,
        customNotes: String,
        dailyCalories: Int?
    ) {
        viewModelScope.launch {
            val current = repository.getProfileSync() ?: UserProfile()
            repository.updateProfile(
                current.copy(
                    primaryGoal = primaryGoal,
                    nativeCuisine = nativeCuisine,
                    stapleFoods = stapleFoods,
                    breakfastPreferences = breakfastPreferences,
                    typicalIngredients = typicalIngredients,
                    customNotes = customNotes,
                    dailyCalorieTarget = dailyCalories
                )
            )
        }
    }
}
