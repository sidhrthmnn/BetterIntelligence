package com.betterintelligence

import kotlinx.coroutines.CancellationException

/** Log the operation and type only. Exception text can contain prompts, URLs or credentials. */
internal fun reportRecoverable(operation: String, failure: Exception) {
    if (failure is CancellationException) throw failure
    java.util.logging.Logger.getLogger("BetterIntelligence")
        .warning("$operation: ${failure.javaClass.simpleName}")
}
