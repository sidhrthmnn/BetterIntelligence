package com.betterintelligence.data

import com.betterintelligence.tasks.TaskAccess

/** The UI's single consent gesture maps to the existing per-request policy.
 * This never creates memory item grants or overrides capability admission. */
internal object ConnectedAppPermissions {
    val taskMask = TaskAccess.entries.fold(0) { mask, access -> mask or access.bit }

    fun isFull(policy: ClientAppPolicyEntity): Boolean =
        policy.isWhitelisted && !policy.isBlocked && policy.allowInference && policy.allowStructuredJson &&
            policy.allowAppContext && policy.allowReadMemory && policy.allowWriteMemory &&
            (policy.taskScopes and taskMask) == taskMask

    fun set(policy: ClientAppPolicyEntity, enabled: Boolean): ClientAppPolicyEntity = policy.copy(
        isWhitelisted = enabled,
        allowInference = enabled,
        allowStructuredJson = enabled,
        allowAppContext = enabled,
        allowReadMemory = enabled,
        allowWriteMemory = enabled,
        taskScopes = if (enabled) taskMask else 0,
    )
}
