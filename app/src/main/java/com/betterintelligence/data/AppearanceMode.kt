package com.betterintelligence.data

enum class AppearanceMode {
    LIGHT,
    AMOLED;

    companion object {
        internal fun fromStorage(saved: String?, legacyDark: String?): AppearanceMode = when (saved) {
            "LIGHT" -> LIGHT
            "DARK", "AMOLED" -> AMOLED
            else -> if (legacyDark == "false") LIGHT else AMOLED
        }
    }
}
