package com.fiber.mymeals.ui.viewmodel

internal class InventoryBudgetRequestGuard {
    private var account: String? = null
    private var revision = 0L

    fun setAccount(token: String?) {
        account = token
        invalidate()
    }

    fun invalidate() {
        revision++
    }

    fun begin(token: String): Long? {
        if (token != account) return null
        invalidate()
        return revision
    }

    fun isCurrent(token: String, requestRevision: Long): Boolean =
        account == token && revision == requestRevision
}