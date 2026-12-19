package com.horace.yaboard

enum class KeyKind { CHAR, SHIFT, BACKSPACE, MODE, MIC, SPACE, ENTER }

data class Key(
    val label: String,
    val kind: KeyKind,
    val output: String = "",
    val weight: Float = 1f,
)

object Layouts {

    // One QWERTY layout. Mode (EN / 粵) changes behavior, not geometry.
    fun qwerty(): List<List<Key>> = listOf(
        "qwertyuiop".map { Key(it.toString(), KeyKind.CHAR, it.toString()) },
        "asdfghjkl".map { Key(it.toString(), KeyKind.CHAR, it.toString()) },
        listOf(
            Key("⇧", KeyKind.SHIFT, weight = 1.5f),
            *"zxcvbnm".map { Key(it.toString(), KeyKind.CHAR, it.toString()) }.toTypedArray(),
            Key("⌫", KeyKind.BACKSPACE, weight = 1.5f),
        ),
        listOf(
            Key("EN", KeyKind.MODE, weight = 1.2f),
            Key("🎤", KeyKind.MIC, weight = 1.2f),
            Key(",", KeyKind.CHAR, ",", weight = 1f),
            Key("space", KeyKind.SPACE, weight = 4f),
            Key(".", KeyKind.CHAR, ".", weight = 1f),
            Key("⏎", KeyKind.ENTER, weight = 1.6f),
        ),
    )
}
