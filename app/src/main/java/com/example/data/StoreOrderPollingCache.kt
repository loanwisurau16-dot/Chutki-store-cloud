package com.example.data

import com.example.model.StoreOrder
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-lifetime cache shared by the foreground dashboard and background
 * order monitor. It intentionally stays in memory only; no customer/order data
 * is persisted to disk.
 */
internal class StoreOrderPollingState {
    val mutex = Mutex()
    var cursor: Long? = null
    val orders = LinkedHashMap<String, StoreOrder>()
    var initialized: Boolean = false
    var lastSuccessfulPollAtMs: Long = 0L

    fun snapshot(): List<StoreOrder> = orders.values
        .sortedByDescending { it.createdAt }
        .take(100)
}

internal object StoreOrderPollingCache {
    private val states = ConcurrentHashMap<String, StoreOrderPollingState>()

    fun forUid(uid: String): StoreOrderPollingState =
        states.computeIfAbsent(uid) { StoreOrderPollingState() }

    fun clear(uid: String?) {
        if (!uid.isNullOrBlank()) states.remove(uid)
    }
}
