package com.fiber.mymeals.ui.viewmodel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryBudgetRequestGuardTest {
    @Test
    fun newerRequestsAndMutationsInvalidateOlderResults() {
        val guard = InventoryBudgetRequestGuard()
        guard.setAccount("account-a")
        val first = checkNotNull(guard.begin("account-a"))
        val second = checkNotNull(guard.begin("account-a"))
        assertFalse(guard.isCurrent("account-a", first))
        assertTrue(guard.isCurrent("account-a", second))
        guard.invalidate()
        assertFalse(guard.isCurrent("account-a", second))
    }

    @Test
    fun accountChangesAndSignOutInvalidateResults() {
        val guard = InventoryBudgetRequestGuard()
        guard.setAccount("account-a")
        val first = checkNotNull(guard.begin("account-a"))
        guard.setAccount("account-b")
        assertFalse(guard.isCurrent("account-a", first))
        assertNull(guard.begin("account-a"))
        val second = checkNotNull(guard.begin("account-b"))
        guard.setAccount(null)
        assertFalse(guard.isCurrent("account-b", second))
        guard.setAccount("account-a")
        assertFalse(guard.isCurrent("account-a", first))
    }
}