package com.fiber.mymeals

import com.fiber.mymeals.data.remote.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class GroceryFirstContractTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun ideaRequestAndResponseMatchServerContract() {
        val request = json.encodeToString(MealIdeaRequest("DINNER", "quick"))
        assertTrue(request.contains("\"meal_type\":\"DINNER\""))
        assertTrue(request.contains("\"request\":\"quick\""))
        val response = json.decodeFromString<MealIdeaDto>("""{"title":"Rice","meal_type":"DINNER","summary":"Warm","ingredients":[{"name":"Rice","quantity":"1 cup"}],"instructions":["Cook"],"estimated_calories":200,"estimated_sugar_grams":1.0,"estimated_protein_grams":4.0,"estimated_carbs_grams":40.0,"estimated_fat_grams":1.0,"rationale":"Pantry"}""")
        assertEquals("DINNER", response.mealType)
        assertEquals("1 cup", response.ingredients.single().quantity)
        assertEquals(200, response.calories)
    }

    @Test
    fun purchaseConflictCanBeConfirmedWithServerVersion() {
        val response = json.decodeFromString<PurchaseError>("""{"detail":{"code":"pantry_confirmation_required","pantry_item":{"id":4,"name":"Rice","quantity":"1 cup","version":3},"purchase_quantity":"2 cups"}}""")
        val pantry = response.detail.pantryItem!!
        val request = json.encodeToString(PurchaseRequest(true, "3 cups", pantry.id, pantry.version, response.detail.purchaseQuantity))
        assertTrue(request.contains("\"pantry_item_id\":4"))
        assertTrue(request.contains("\"pantry_version\":3"))
        assertTrue(request.contains("\"purchase_quantity\":\"2 cups\""))
        assertTrue(request.contains("\"final_quantity\":\"3 cups\""))
    }

    @Test
    fun clearedGroceryIdsMatchServerResponse() {
        val result = json.decodeFromString<ClearedGroceries>("""{"removed_ids":[4,9]}""")
        assertEquals(listOf(4L, 9L), result.removedIds)
    }

    @Test
    fun personaAndMealLogRetainServerFields() {
        val persona = json.decodeFromString<PersonaDto>("""{"status":"stale","source_revision":2,"generated_revision":1,"updated_at":123,"summary":{"food_preferences":["Rice"],"routines":[],"uncertain_hypotheses":["Maybe spicy"]}}""")
        assertEquals("stale", persona.status)
        assertEquals("Maybe spicy", persona.summary!!.uncertainHypotheses.single())
        val current = json.decodeFromString<PersonaDto>("""{"status":"ready","source_revision":3,"effective_max_grocery_items":12,"summary":{"food_preferences":[],"routines":[],"uncertain_hypotheses":[],"max_grocery_items":12,"venue_search_area":"Seattle"}}""")
        assertEquals(12, current.effectiveMaxGroceryItems)
        assertEquals(12, current.summary!!.maxGroceryItems)
        assertEquals("Seattle", current.summary!!.venueSearchArea)
        val meal = json.encodeToString(BackendMealLogMutation(title = "Rice", source = "COOKED", mealType = "LUNCH"))
        assertTrue(meal.contains("\"meal_type\":\"LUNCH\""))
    }

    @Test
    fun groceryDtoRetainsManualFlag() {
        val manual = json.decodeFromString<BackendGroceryDto>("""{"id":7,"name":"Avocados","quantity":"4","category":"Produce","is_purchased":false,"is_manual":true}""")
        assertTrue(manual.isManual)
        val generated = json.decodeFromString<BackendGroceryDto>("""{"id":8,"name":"Rice","quantity":"1 kg","category":"Pantry"}""")
        assertFalse(generated.isManual)
    }
}