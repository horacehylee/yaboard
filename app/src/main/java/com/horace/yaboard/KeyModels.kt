package com.horace.yaboard

enum class KeyKind { CHAR, SHIFT, BACKSPACE, MODE, GLOBE, SPACE, ENTER, SYMBOLS_TOGGLE }

enum class EnterIcon(val glyph: String) {
    ENTER("⏎"),
    SEARCH("🔍"),
    SEND("➤"),
    GO("→"),
}

enum class ToolbarAction { GRID, EMOJI, CLIPBOARD, SETTINGS, MIC }

enum class BottomAction { HIDE, SWITCH_IME }

data class Key(
    val label: String,
    val kind: KeyKind,
    val output: String = "",
    val weight: Float = 1f,
    val hint: String = "",
)

data class Row(val keys: List<Key>, val offset: Float = 0f)

object Layouts {

    // Cangjie radicals by letter key, shown as the main label in CJK modes.
    val radicals: Map<Char, String> = mapOf(
        'a' to "日", 'b' to "月", 'c' to "金", 'd' to "木", 'e' to "水",
        'f' to "火", 'g' to "土", 'h' to "竹", 'i' to "戈", 'j' to "十",
        'k' to "大", 'l' to "中", 'm' to "一", 'n' to "弓", 'o' to "人",
        'p' to "心", 'q' to "手", 'r' to "口", 's' to "尸", 't' to "廿",
        'u' to "山", 'v' to "女", 'w' to "田", 'x' to "卜", 'y' to "難",
    )

    fun letters(): List<Row> = listOf(
        Row("qwertyuiop".mapIndexed { i, c -> Key(c.toString(), KeyKind.CHAR, c.toString(), hint = "${(i + 1) % 10}") }, offset = 0.15f),
        Row("asdfghjkl".map { Key(it.toString(), KeyKind.CHAR, it.toString()) }, offset = 0.6f),
        Row(
            listOf(
                Key("⇧", KeyKind.SHIFT, weight = 1.3f),
                Key("z", KeyKind.CHAR, "z"), Key("x", KeyKind.CHAR, "x"),
                Key("c", KeyKind.CHAR, "c"), Key("v", KeyKind.CHAR, "v"),
                Key("b", KeyKind.CHAR, "b"), Key("n", KeyKind.CHAR, "n"),
                Key("m", KeyKind.CHAR, "m"),
                Key("⌫", KeyKind.BACKSPACE, weight = 1.3f),
            ),
        ),
        Row(
            listOf(
                Key("EN", KeyKind.MODE, weight = 1.1f),
                Key("123", KeyKind.SYMBOLS_TOGGLE, weight = 1.1f),
                Key(",", KeyKind.CHAR, ",", weight = 0.9f),
                Key("🌐", KeyKind.GLOBE, weight = 0.9f),
                Key("EN", KeyKind.SPACE, weight = 3.2f),
                Key(".", KeyKind.CHAR, ".", weight = 0.9f),
                Key("⏎", KeyKind.ENTER, weight = 1.5f),
            ),
        ),
    )

    fun symbols(): List<Row> = listOf(
        Row("1234567890".map { Key(it.toString(), KeyKind.CHAR, it.toString()) }),
        Row("@#$%&-+()".map { Key(it.toString(), KeyKind.CHAR, it.toString()) }, offset = 0.5f),
        Row(
            listOf(
                Key("*", KeyKind.CHAR, "*", weight = 1.3f),
                Key("\"", KeyKind.CHAR, "\""), Key("'", KeyKind.CHAR, "'"),
                Key(":", KeyKind.CHAR, ":"), Key(";", KeyKind.CHAR, ";"),
                Key("!", KeyKind.CHAR, "!"), Key("?", KeyKind.CHAR, "?"),
                Key("⌫", KeyKind.BACKSPACE, weight = 1.3f),
            ),
        ),
        Row(
            listOf(
                Key("ABC", KeyKind.SYMBOLS_TOGGLE, weight = 1.3f),
                Key(",", KeyKind.CHAR, ",", weight = 1f),
                Key("_", KeyKind.CHAR, "_", weight = 1f),
                Key("space", KeyKind.SPACE, weight = 3.6f),
                Key(".", KeyKind.CHAR, ".", weight = 1f),
                Key("⏎", KeyKind.ENTER, weight = 1.6f),
            ),
        ),
    )
}
