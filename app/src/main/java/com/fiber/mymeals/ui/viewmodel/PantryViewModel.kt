package com.fiber.mymeals.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.remote.BackendApiService
import com.fiber.mymeals.data.remote.BackendPantryItemDto
import com.fiber.mymeals.data.remote.BackendPantryItemMutation
import com.fiber.mymeals.data.remote.BackendRecipeSuggestionDto
import com.fiber.mymeals.data.remote.BackendRecipeSuggestionRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PantryViewModel(application: Application) : AndroidViewModel(application) {
    private val database = MealDatabase.getDatabase(application)
    private val api = BackendApiService()

    private val _items = MutableStateFlow<List<BackendPantryItemDto>>(emptyList())
    val items: StateFlow<List<BackendPantryItemDto>> = _items.asStateFlow()

    private val _recipes = MutableStateFlow<List<BackendRecipeSuggestionDto>>(emptyList())
    val recipes: StateFlow<List<BackendRecipeSuggestionDto>> = _recipes.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isSuggesting = MutableStateFlow(false)
    val isSuggesting: StateFlow<Boolean> = _isSuggesting.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var idToken: String? = null

    init {
        viewModelScope.launch {
            updateIdToken(database.profileDao().getProfileSync()?.lastIdToken)
        }
    }

    fun updateIdToken(token: String?) {
        if (token.isNullOrBlank() || token == idToken) return
        idToken = token
        refresh()
    }

    fun dismissError() {
        _error.value = null
    }

    fun refresh() {
        val token = idToken ?: return
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null
            try {
                _items.value = api.fetchPantry(token)
                    ?: throw IllegalStateException("Could not load your pantry. Check your connection and sign in again.")
            } catch (error: Exception) {
                _error.value = error.localizedMessage ?: "Could not load your pantry."
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun addItem(name: String, quantity: String, category: String, notes: String) {
        val token = idToken ?: return failSignedOut()
        viewModelScope.launch {
            _error.value = null
            try {
                api.addPantryItem(token, BackendPantryItemMutation(name.trim(), quantity.trim(), category, notes.trim()))
                    ?: throw IllegalStateException("Could not save ingredient.")
                refresh()
            } catch (error: Exception) {
                _error.value = error.localizedMessage ?: "Could not save ingredient."
            }
        }
    }

    fun removeItem(itemId: Long) {
        val token = idToken ?: return failSignedOut()
        viewModelScope.launch {
            _error.value = null
            try {
                if (!api.deletePantryItem(token, itemId)) throw IllegalStateException("Could not remove ingredient.")
                _items.value = _items.value.filterNot { it.id == itemId }
            } catch (error: Exception) {
                _error.value = error.localizedMessage ?: "Could not remove ingredient."
            }
        }
    }

    fun suggestRecipes(maxAdditionalIngredients: Int, mealType: String?) {
        val token = idToken ?: return failSignedOut()
        viewModelScope.launch {
            _isSuggesting.value = true
            _error.value = null
            try {
                val response = api.suggestRecipes(
                    token,
                    BackendRecipeSuggestionRequest(
                        count = 5,
                        maxAdditionalIngredients = maxAdditionalIngredients,
                        mealType = mealType,
                    ),
                ) ?: throw IllegalStateException("Could not suggest recipes. Check your connection and pantry.")
                _recipes.value = response.recipes
            } catch (error: Exception) {
                _error.value = error.localizedMessage ?: "Could not suggest recipes."
            } finally {
                _isSuggesting.value = false
            }
        }
    }

    private fun failSignedOut() {
        _error.value = "Sign in with Google to manage your shared pantry."
    }
}
