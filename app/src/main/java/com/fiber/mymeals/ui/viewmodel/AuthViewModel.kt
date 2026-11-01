package com.fiber.mymeals.ui.viewmodel

import android.app.Application
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.fiber.mymeals.BuildConfig
import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.model.GroceryItem
import com.fiber.mymeals.data.model.MealType
import com.fiber.mymeals.data.model.PlannedMeal
import com.fiber.mymeals.data.model.UserProfile
import com.fiber.mymeals.data.model.WeeklyPlan
import com.fiber.mymeals.data.repository.MealRepository
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AuthState(
    val isSignedIn: Boolean = false,
    val userName: String? = null,
    val userEmail: String? = null,
    val userPhotoUrl: String? = null,
    val idToken: String? = null,
    val isSyncing: Boolean = false,
    val lastSyncMessage: String? = null
)

class AuthViewModel(application: Application) : AndroidViewModel(application) {
    private val db = MealDatabase.getDatabase(application)
    private val credentialManager = CredentialManager.create(application)

    private val _authState = MutableStateFlow(AuthState())
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    init {
        viewModelScope.launch {
            val profile = db.profileDao().getProfileSync()
            if (profile != null && profile.email.isNotBlank()) {
                _authState.value = _authState.value.copy(
                    isSignedIn = true,
                    userName = profile.displayName,
                    userEmail = profile.email,
                    userPhotoUrl = profile.photoUrl,
                    idToken = profile.lastIdToken
                )
            }
        }
    }

    fun signInWithGoogle(context: Context) {
        val clientId = BuildConfig.GOOGLE_CLIENT_ID
        if (clientId.isBlank()) {
            _authState.value = _authState.value.copy(
                lastSyncMessage = "Google Client ID is missing. Check client_secret.json."
            )
            return
        }

        viewModelScope.launch {
            try {
                val googleIdOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(clientId)
                    .setAutoSelectEnabled(false)
                    .build()

                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()

                val result = credentialManager.getCredential(context = context, request = request)
                val credential = result.credential

                if (credential is androidx.credentials.CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                    val name = googleIdTokenCredential.displayName ?: "Google User"
                    val email = googleIdTokenCredential.id
                    val idToken = googleIdTokenCredential.idToken

                    val photoUriString = googleIdTokenCredential.profilePictureUri?.toString()

                    _authState.value = _authState.value.copy(
                        userName = name,
                        userEmail = email,
                        userPhotoUrl = photoUriString,
                        idToken = idToken,
                        isSyncing = true,
                        lastSyncMessage = "Syncing your meal plan..."
                    )

                    // Persist to user profile
                    val currentProfile = db.profileDao().getProfileSync() ?: UserProfile()
                    val updatedProfile = currentProfile.copy(
                        displayName = name,
                        email = email,
                        photoUrl = photoUriString,
                        lastIdToken = idToken
                    )
                    db.profileDao().saveProfile(updatedProfile)

                    // Sync with backend API
                    var importedSharedPlan = false
                    var synchronizedSharedPlan = false
                    if (idToken.isNotBlank()) {
                        val apiService = com.fiber.mymeals.data.remote.BackendApiService()
                        apiService.verifyToken(idToken)

                        // Sync preferences: merge non-blank values rather than overwriting
                        val remotePrefs = apiService.fetchPreferences(idToken)
                        if (remotePrefs != null) {
                            val remoteTimestamp = remotePrefs.updatedAt ?: 0L
                            val localTimestamp = updatedProfile.updatedAt

                            if (remoteTimestamp >= localTimestamp) {
                                // Remote database has newer or equal timestamp: update local cache
                                val syncedProfile = updatedProfile.copy(
                                    primaryGoal = remotePrefs.primaryGoal,
                                    nativeCuisine = remotePrefs.nativeCuisine,
                                    stapleFoods = remotePrefs.stapleFoods,
                                    breakfastPreferences = remotePrefs.breakfastPreferences,
                                    typicalIngredients = remotePrefs.typicalIngredients,
                                    preferredRecipeSources = remotePrefs.preferredRecipeSources,
                                    customNotes = remotePrefs.customNotes,
                                    dailyCalorieTarget = remotePrefs.dailyCalories,
                                    venueSearchArea = remotePrefs.venueSearchArea,
                                    updatedAt = remoteTimestamp
                                )
                                db.profileDao().saveProfile(syncedProfile)
                            } else {
                                // Local cache has newer offline modifications: commit to remote database
                                apiService.syncPreferences(idToken, updatedProfile)
                            }
                        } else {
                            db.profileDao().saveProfile(updatedProfile)
                            apiService.syncPreferences(idToken, updatedProfile)
                        }

                        val remotePlan = apiService.fetchCurrentPlan(idToken)
                        if (remotePlan != null) {
                            db.withTransaction {
                                val planDao = db.weeklyPlanDao()
                                val previousPlan = planDao.getPlanForStartDate(remotePlan.weekStartDate)
                                val localPlan = WeeklyPlan(
                                    id = previousPlan?.id ?: 0,
                                    weekStartDate = remotePlan.weekStartDate,
                                    summary = remotePlan.summary,
                                    isActive = true
                                )
                                val planId = planDao.insertPlan(localPlan)
                                planDao.deactivateOtherPlans(planId)

                                if (previousPlan != null) {
                                    db.plannedMealDao().deleteMealsForPlan(previousPlan.id)
                                    db.groceryDao().clearItemsForPlan(previousPlan.id)
                                }

                                db.plannedMealDao().insertMeals(remotePlan.meals.map { meal ->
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

                                db.groceryDao().insertItems(remotePlan.groceries.map { grocery ->
                                    GroceryItem(
                                        weeklyPlanId = planId,
                                        name = grocery.name,
                                        quantity = grocery.quantity,
                                        category = grocery.category,
                                        isPurchased = grocery.isPurchased
                                    )
                                })
                            }
                            importedSharedPlan = true
                        } else {
                            synchronizedSharedPlan = MealRepository(db).syncWithBackend(idToken)
                        }
                    }

                    _authState.value = _authState.value.copy(
                        isSignedIn = true,
                        isSyncing = false,
                        lastSyncMessage = if (importedSharedPlan || synchronizedSharedPlan) {
                            "Signed in as $name. Shared meal plan synced."
                        } else {
                            "Signed in as $name. No local or shared plan found."
                        }
                    )
                }
            } catch (e: Exception) {
                val msg = if (e.message?.contains("28444") == true || e.message?.contains("DEVELOPER_ERROR") == true) {
                    "Google Console Error (28444): Please add Android Client ID with package 'com.fiber.mymeals' and your SHA-1 to Google Cloud Console project 'YOUR_GCP_PROJECT_ID'."
                } else {
                    "Sign-in error: ${e.localizedMessage}"
                }
                _authState.value = _authState.value.copy(
                    isSyncing = false,
                    lastSyncMessage = msg
                )
            }
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            val profile = db.profileDao().getProfileSync()
            val token = _authState.value.idToken ?: profile?.lastIdToken
            if (token.isNullOrBlank()) {
                _authState.value = _authState.value.copy(lastSyncMessage = "Please sign in to sync data.")
                return@launch
            }

            _authState.value = _authState.value.copy(isSyncing = true, lastSyncMessage = "Syncing with database...")
            try {
                val currentProfile = profile ?: UserProfile()
                val apiService = com.fiber.mymeals.data.remote.BackendApiService()
                val repo = MealRepository(db)

                val remotePrefs = apiService.fetchPreferences(token)
                if (remotePrefs != null) {
                    val remoteTimestamp = remotePrefs.updatedAt ?: 0L
                    val localTimestamp = currentProfile.updatedAt

                    if (remoteTimestamp >= localTimestamp) {
                        val synced = currentProfile.copy(
                            primaryGoal = remotePrefs.primaryGoal,
                            nativeCuisine = remotePrefs.nativeCuisine,
                            stapleFoods = remotePrefs.stapleFoods,
                            breakfastPreferences = remotePrefs.breakfastPreferences,
                            typicalIngredients = remotePrefs.typicalIngredients,
                            preferredRecipeSources = remotePrefs.preferredRecipeSources,
                            customNotes = remotePrefs.customNotes,
                            dailyCalorieTarget = remotePrefs.dailyCalories,
                            venueSearchArea = remotePrefs.venueSearchArea,
                            updatedAt = remoteTimestamp
                        )
                        db.profileDao().saveProfile(synced)
                    } else {
                        apiService.syncPreferences(token, currentProfile)
                    }
                } else {
                    apiService.syncPreferences(token, currentProfile)
                }

                val remotePlan = apiService.fetchCurrentPlan(token)
                if (remotePlan != null) {
                    db.withTransaction {
                        val planDao = db.weeklyPlanDao()
                        val previousPlan = planDao.getPlanForStartDate(remotePlan.weekStartDate)
                        val localPlan = WeeklyPlan(
                            id = previousPlan?.id ?: 0,
                            weekStartDate = remotePlan.weekStartDate,
                            summary = remotePlan.summary,
                            isActive = true
                        )
                        val planId = planDao.insertPlan(localPlan)
                        planDao.deactivateOtherPlans(planId)
                        db.plannedMealDao().deleteMealsForPlan(planId)
                        db.groceryDao().clearItemsForPlan(planId)
                        db.plannedMealDao().insertMeals(remotePlan.meals.map { meal ->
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
                        db.groceryDao().insertItems(remotePlan.groceries.map { grocery ->
                            GroceryItem(
                                weeklyPlanId = planId,
                                name = grocery.name,
                                quantity = grocery.quantity,
                                category = grocery.category,
                                isPurchased = grocery.isPurchased
                            )
                        })
                    }
                    _authState.value = _authState.value.copy(
                        isSyncing = false,
                        lastSyncMessage = "Synced latest plan & preferences from database!"
                    )
                } else {
                    val pushed = repo.syncWithBackend(token)
                    _authState.value = _authState.value.copy(
                        isSyncing = false,
                        lastSyncMessage = if (pushed) {
                            "Synced local plan & preferences to database!"
                        } else {
                            "Preferences synced; no shared plan is available yet."
                        }
                    )
                }
            } catch (e: Exception) {
                _authState.value = _authState.value.copy(
                    isSyncing = false,
                    lastSyncMessage = "Sync failed: ${e.localizedMessage}"
                )
            }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (_: Exception) {}

            _authState.value = AuthState(
                isSignedIn = false,
                lastSyncMessage = "Signed out"
            )
        }
    }

}
