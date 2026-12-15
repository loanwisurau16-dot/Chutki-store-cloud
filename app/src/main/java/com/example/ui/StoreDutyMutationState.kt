package com.example.ui

import com.example.model.StoreProfile

/**
 * Holds a local availability state while the Worker saves it and the next
 * profile snapshot confirms the authoritative D1 value.
 */
internal data class StoreDutyMutationState(
    val optimisticIsOpen: Boolean? = null,
    val isUpdating: Boolean = false,
    val awaitingServerEcho: Boolean = false,
    val baselineUpdatedAt: Long = 0L
)

internal fun shouldClearStoreDutyOverride(
    mutation: StoreDutyMutationState,
    serverProfile: StoreProfile
): Boolean = mutation.awaitingServerEcho &&
    serverProfile.updatedAt > mutation.baselineUpdatedAt
