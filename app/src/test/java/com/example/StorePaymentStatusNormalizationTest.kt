package com.example

import com.example.model.normalizeStorePaymentStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class StorePaymentStatusNormalizationTest {
    @Test
    fun verifiedD1StatusIsRecognizedByStoreDispatchGate() {
        assertEquals("VERIFIED", normalizeStorePaymentStatus("verified"))
        assertEquals("VERIFIED", normalizeStorePaymentStatus(" Verified "))
    }

    @Test
    fun pendingD1StatusRemainsPendingAndDoesNotBecomeVerified() {
        assertEquals("PENDING_VERIFICATION", normalizeStorePaymentStatus("pending_verification"))
        assertEquals("COD", normalizeStorePaymentStatus("cod"))
    }
}
