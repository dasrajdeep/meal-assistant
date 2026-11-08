package com.fiber.mymeals.data.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GroceryMutexTest {
    @Test
    fun snapshotFinishesBeforeQueuedMutation() = runBlocking {
        withTimeout(5_000) {
            val fetched = CompletableDeferred<Unit>()
            val applySnapshot = CompletableDeferred<Unit>()
            val events = mutableListOf<String>()
            val snapshot = launch(start = CoroutineStart.UNDISPATCHED) {
                MealRepository.groceryMutex.withLock {
                    events.add("fetch")
                    fetched.complete(Unit)
                    applySnapshot.await()
                    events.add("cache")
                }
            }
            fetched.await()
            val mutation = async(start = CoroutineStart.UNDISPATCHED) {
                MealRepository.groceryMutex.withLock { events.add("mutation") }
            }
            assertFalse(mutation.isCompleted)
            applySnapshot.complete(Unit)
            snapshot.join()
            mutation.await()
            assertEquals(listOf("fetch", "cache", "mutation"), events)
        }
    }

    @Test
    fun cancelledOwnerReleasesLockForWaitingOperation() = runBlocking {
        withTimeout(5_000) {
            val acquired = CompletableDeferred<Unit>()
            val owner = launch(start = CoroutineStart.UNDISPATCHED) {
                MealRepository.groceryMutex.withLock {
                    acquired.complete(Unit)
                    CompletableDeferred<Unit>().await()
                }
            }
            acquired.await()
            val waiter = async(start = CoroutineStart.UNDISPATCHED) {
                MealRepository.groceryMutex.withLock { "completed" }
            }
            assertFalse(waiter.isCompleted)
            owner.cancelAndJoin()
            assertEquals("completed", waiter.await())
        }
    }
}