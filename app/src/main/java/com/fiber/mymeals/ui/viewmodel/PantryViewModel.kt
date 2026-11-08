package com.fiber.mymeals.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.remote.BackendApiService
import com.fiber.mymeals.data.remote.BackendPantryItemDto
import com.fiber.mymeals.data.remote.BackendPantryItemMutation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PantryViewModel(application: Application) : AndroidViewModel(application) {
    private val database = MealDatabase.getDatabase(application)
    private val api = BackendApiService()

    private val _items = MutableStateFlow<List<BackendPantryItemDto>>(emptyList())
    val items: StateFlow<List<BackendPantryItemDto>> = _items.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _isAdding = MutableStateFlow(false)
    val isAdding: StateFlow<Boolean> = _isAdding.asStateFlow()

    private val _pendingItemIds = MutableStateFlow<Set<Long>>(emptySet())
    val pendingItemIds: StateFlow<Set<Long>> = _pendingItemIds.asStateFlow()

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

    fun addItem(name: String, quantity: String, category: String, notes: String, onSuccess: () -> Unit = {}) {
        val token = idToken ?: return failSignedOut()
        if (_isAdding.value) return
        if (_items.value.any { it.name.equals(name.trim(), ignoreCase = true) }) {
            _error.value = "This ingredient is already in your pantry."
            return
        }
        _isAdding.value = true
        viewModelScope.launch {
            _error.value = null
            try {
                val saved = api.addPantryItem(token, BackendPantryItemMutation(name.trim(), quantity.trim(), category, notes.trim()))
                    ?: throw IllegalStateException("Could not save ingredient.")
                _items.value = _items.value.filterNot { it.id == saved.id } + saved
                onSuccess()
            } catch (error: Exception) {
                _error.value = error.localizedMessage ?: "Could not save ingredient."
            } finally {
                _isAdding.value = false
            }
        }
    }

    fun updateCategory(itemId: Long, category: String) {
        val token = idToken ?: return failSignedOut()
        if (itemId in _pendingItemIds.value) return
        _pendingItemIds.value = _pendingItemIds.value + itemId
        viewModelScope.launch {
            _error.value = null
            try {
                val saved = api.updatePantryCategory(token, itemId, category)
                _items.value = _items.value.map { if (it.id == itemId) saved else it }
            } catch (error: Exception) {
                _error.value = error.localizedMessage ?: "Could not update category."
            } finally {
                _pendingItemIds.value = _pendingItemIds.value - itemId
            }
        }
    }

    fun removeItem(itemId: Long) {
        val token = idToken ?: return failSignedOut()
        if (itemId in _pendingItemIds.value) return
        _pendingItemIds.value = _pendingItemIds.value + itemId
        viewModelScope.launch {
            _error.value = null
            try {
                if (!api.deletePantryItem(token, itemId)) throw IllegalStateException("Could not remove ingredient.")
                _items.value = _items.value.filterNot { it.id == itemId }
            } catch (error: Exception) {
                _error.value = error.localizedMessage ?: "Could not remove ingredient."
            } finally {
                _pendingItemIds.value = _pendingItemIds.value - itemId
            }
        }
    }

    private fun failSignedOut() {
        _error.value = "Sign in with Google to manage your shared pantry."
    }
}
