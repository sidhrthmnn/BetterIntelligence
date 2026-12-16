package com.betterintelligence.data

import android.content.Context

/** Preserve the existing files, including synchronous setup checkpoints read by workers. */
internal class SetupPreferences(context: Context) {
    val automatic = context.getSharedPreferences("automatic_setup", Context.MODE_PRIVATE)
    private val terms = context.getSharedPreferences("model_terms", Context.MODE_PRIVATE)
    val pending get() = automatic.getBoolean(PENDING, false)
    val gemmaAccepted get() = terms.getBoolean(GEMMA, false)
    fun acceptGemma() = terms.edit().putBoolean(GEMMA, true).apply()

    companion object {
        const val PENDING = "pending"
        private const val GEMMA = "gemma"
    }
}
