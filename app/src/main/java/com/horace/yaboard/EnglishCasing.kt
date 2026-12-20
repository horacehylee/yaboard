package com.horace.yaboard

import java.util.Locale

/** Converts uppercase streaming-ASR output into sentence case. */
object EnglishCasing {
    private val acronyms = mapOf(
        "ai" to "AI",
        "api" to "API",
        "cpu" to "CPU",
        "gps" to "GPS",
        "html" to "HTML",
        "http" to "HTTP",
        "json" to "JSON",
        "ok" to "OK",
        "pdf" to "PDF",
        "tv" to "TV",
        "ui" to "UI",
        "usb" to "USB",
        "url" to "URL",
        "wifi" to "Wi-Fi",
    )
    private val sentenceStart = Regex("(^|[.?!]\\s+|\\n\\s*)([a-z])")

    fun apply(text: String): String {
        if (text.isBlank()) return text
        var result = text.lowercase(Locale.ROOT)
        result = result.replace(Regex("\\bi\\b"), "I")
        acronyms.forEach { (word, display) ->
            result = result.replace(
                Regex("\\b${Regex.escape(word)}\\b", RegexOption.IGNORE_CASE),
                display,
            )
        }
        return result.replace(sentenceStart) { match ->
            match.groupValues[1] + match.groupValues[2].uppercase(Locale.ROOT)
        }
    }
}
