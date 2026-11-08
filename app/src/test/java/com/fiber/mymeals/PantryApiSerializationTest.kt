package com.fiber.mymeals

import com.fiber.mymeals.data.remote.BackendPantryItemDto
import com.fiber.mymeals.data.remote.BackendInventoryBudgetDto
import com.fiber.mymeals.data.remote.BackendPantryCategoryMutation
import com.fiber.mymeals.data.remote.BackendRecipeSuggestionRequest
import com.fiber.mymeals.data.remote.BackendRecipeSuggestionResponse
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class PantryApiSerializationTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun inventoryBudgetUsesServerCountsAndNullableLimit() {
        val budget = json.decodeFromString<BackendInventoryBudgetDto>(
            """{"excluded_count":4,"grocery_count":2,"total_count":5,"limit":null,"remaining":null}"""
        )
        assertEquals(4, budget.excludedCount)
        assertEquals(2, budget.groceryCount)
        assertEquals(5, budget.totalCount)
        assertEquals(null, budget.limit)
        assertEquals(null, budget.remaining)
    }

    @Test
    fun inventoryBudgetPreservesFiniteLimitAndRemaining() {
        val budget = json.decodeFromString<BackendInventoryBudgetDto>(
            """{"excluded_count":4,"grocery_count":2,"total_count":5,"limit":8,"remaining":6}"""
        )
        assertEquals(8, budget.limit)
        assertEquals(6, budget.remaining)
    }

    @Test
    fun categoryPatchDoesNotSerializeOtherPantryFields() {
        assertEquals("""{"category":"Oils & Fats"}""", json.encodeToString(BackendPantryCategoryMutation("Oils & Fats")))
    }

    @Test
    fun pantryAndSuggestionContractsUseBackendFieldNames() {
        val pantry = BackendPantryItemDto(id = 7, name = "Chickpeas", quantity = "2 cans", createdAt = 1234)
        val pantryJson = json.encodeToString(pantry)
        assertEquals(true, pantryJson.contains("\"created_at\":1234"))

        val requestJson = json.encodeToString(BackendRecipeSuggestionRequest(maxAdditionalIngredients = 2))
        assertEquals(true, requestJson.contains("\"max_additional_ingredients\":2"))

        val response = json.decodeFromString<BackendRecipeSuggestionResponse>("""
            {"recipes":[{"title":"Chickpea bowl","ingredients_available":[{"name":"Chickpeas"}],"ingredients_to_get":[{"name":"Lemon"}]}]}
        """.trimIndent())
        assertEquals("Chickpeas", response.recipes.single().ingredientsAvailable.single().name)
        assertEquals("Lemon", response.recipes.single().ingredientsToGet.single().name)
    }
}
