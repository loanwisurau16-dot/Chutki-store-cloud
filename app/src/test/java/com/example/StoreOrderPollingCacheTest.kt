package com.example

import com.example.data.StoreOrderPollingCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class StoreOrderPollingCacheTest {
    @Test
    fun repositorySubscriptionsReuseCursorAndSnapshotState() {
        val first = StoreOrderPollingCache.forUid("store-cache-test")
        first.cursor = 42L
        first.initialized = true

        val second = StoreOrderPollingCache.forUid("store-cache-test")

        assertSame(first, second)
        assertEquals(42L, second.cursor)
        assertEquals(true, second.initialized)
        StoreOrderPollingCache.clear("store-cache-test")
    }

    @Test
    fun signOutClearsTheCachedStoreSession() {
        val first = StoreOrderPollingCache.forUid("store-clear-test")
        first.cursor = 99L

        StoreOrderPollingCache.clear("store-clear-test")
        val second = StoreOrderPollingCache.forUid("store-clear-test")

        assertNotSame(first, second)
        assertEquals(null, second.cursor)
        StoreOrderPollingCache.clear("store-clear-test")
    }
}
