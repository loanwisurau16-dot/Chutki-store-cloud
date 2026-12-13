package com.example

import com.example.data.isCommittedStoreOrderRejection
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreOrderRejectionTest {
    @Test
    fun recognizesCancellationCommittedByThisStore() {
        assertTrue(
            isCommittedStoreOrderRejection(
                status = "cancelled",
                cancelledBy = "store",
                cancelReason = "Item Out of Stock",
                requestedReason = "Item Out of Stock"
            )
        )
    }

    @Test
    fun doesNotTreatCustomerOrAdminCancellationAsStoreRejection() {
        assertFalse(isCommittedStoreOrderRejection("cancelled", "customer", "Item Out of Stock", "Item Out of Stock"))
        assertFalse(isCommittedStoreOrderRejection("cancelled", "admin", "Item Out of Stock", "Item Out of Stock"))
    }

    @Test
    fun doesNotTreatUnchangedOrDifferentReasonOrderAsCommitted() {
        assertFalse(isCommittedStoreOrderRejection("placed", "store", "Item Out of Stock", "Item Out of Stock"))
        assertFalse(isCommittedStoreOrderRejection("cancelled", "store", "Other reason", "Item Out of Stock"))
    }

    @Test
    fun matchesTheSameServerTruncatedReason() {
        val reason = "x".repeat(600)
        assertTrue(isCommittedStoreOrderRejection("cancelled", "store", reason.take(500), reason))
    }
}
