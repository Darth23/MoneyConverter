package com.example.model

import java.util.Locale

enum class AppLanguage(
    val tag: String,
    val nativeName: String,
    val flag: String,
) {
    ES("es", "Español", "🇪🇸"),
    EN("en", "English", "🇺🇸"),
    FR("fr", "Français", "🇫🇷"),
    PT("pt", "Português", "🇧🇷");

    companion object {
        val all: List<AppLanguage> = entries

        fun fromTag(raw: String?): AppLanguage {
            val normalized = raw?.trim()?.lowercase(Locale.ROOT)?.take(2)
            return entries.firstOrNull { it.tag == normalized } ?: ES
        }
    }
}
