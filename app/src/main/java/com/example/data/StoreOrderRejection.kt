package com.example.data

/**
 * Confirms that a rejected Store order actually committed in D1. This is used
 * after a lost/failed HTTP response so the app does not report failure for a
 * cancellation that the Worker already completed.
 */
internal fun isCommittedStoreOrderRejection(
    status: String?,
    cancelledBy: String?,
    cancelReason: String?,
    requestedReason: String
): Boolean {
    val expectedReason = requestedReason.trim().take(500)
    return status.equals("cancelled", ignoreCase = true) &&
        cancelledBy.equals("store", ignoreCase = true) &&
        cancelReason.orEmpty().trim() == expectedReason
}
