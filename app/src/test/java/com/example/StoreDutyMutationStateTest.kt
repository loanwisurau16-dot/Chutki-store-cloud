package com.example

import com.example.model.StoreProfile
import com.example.ui.StoreDutyMutationState
import com.example.ui.shouldClearStoreDutyOverride
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreDutyMutationStateTest {
    @Test
    fun keepsOptimisticStateUntilANewerServerProfileArrives() {
        val pending = StoreDutyMutationState(
            optimisticIsOpen = true,
            awaitingServerEcho = true,
            baselineUpdatedAt = 100L
        )
        assertFalse(shouldClearStoreDutyOverride(pending, StoreProfile(isOpen = false, updatedAt = 100L)))
        assertTrue(shouldClearStoreDutyOverride(pending, StoreProfile(isOpen = true, updatedAt = 101L)))
    }

    @Test
    fun newerServerSnapshotWinsEvenWhenAdminChangedTheStatusAgain() {
        val pending = StoreDutyMutationState(
            optimisticIsOpen = true,
            awaitingServerEcho = true,
            baselineUpdatedAt = 100L
        )
        assertTrue(shouldClearStoreDutyOverride(pending, StoreProfile(isOpen = false, updatedAt = 120L)))
    }

    @Test
    fun doesNotClearWhileTheWorkerRequestIsStillInFlight() {
        val pending = StoreDutyMutationState(
            optimisticIsOpen = true,
            isUpdating = true,
            awaitingServerEcho = false,
            baselineUpdatedAt = 100L
        )
        assertFalse(shouldClearStoreDutyOverride(pending, StoreProfile(isOpen = true, updatedAt = 200L)))
    }
}
