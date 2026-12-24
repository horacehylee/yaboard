package com.horace.yaboard

enum class KeyKind { CHAR, SHIFT, BACKSPACE, LANG, SPACE, ENTER, SYMBOLS_TOGGLE, PAGE_TOGGLE }

// Drawn by KeyboardView as monochrome vector icons on the accent pill.
enum class EnterIcon(val res: Int) {
    ENTER(R.drawable.ic_return),
    SEARCH(R.drawable.ic_search),
    SEND(R.drawable.ic_send),
    GO(R.drawable.ic_go),
}

enum class ToolbarAction { EMOJI, CLIPBOARD, SETTINGS, MIC, BACK }

// Resolves the keyboard shown on relaunch: a fixed language keyboard, or the
// one the globe key last toggled to ("LAST"). Values match Mode.persist in
// ImeService; unknown startup values open in English.
fun startupModePersist(startup: String?, last: String?, chosenCjk: String?): String = when {
    startup == "CJ3" || startup == "QUICK" -> startup
    startup == "LAST" ->
        if (last == null || last == "EN") {
            "EN"
        } else {
            chosenCjk.takeIf { it == "CJ3" || it == "QUICK" } ?: "CJ3"
        }
    else -> "EN"
}

data class Key(
    val label: String,
    val kind: KeyKind,
    val output: String = "",
    val weight: Float = 1f,
    val hint: String = "",
)

data class Row(val keys: List<Key>)

object Layouts {

    // Cangjie radicals by letter key, shown as the main label in CJK modes.
    val radicals: Map<Char, String> = mapOf(
        'a' to "日", 'b' to "月", 'c' to "金", 'd' to "木", 'e' to "水",
        'f' to "火", 'g' to "土", 'h' to "竹", 'i' to "戈", 'j' to "十",
        'k' to "大", 'l' to "中", 'm' to "一", 'n' to "弓", 'o' to "人",
        'p' to "心", 'q' to "手", 'r' to "口", 's' to "尸", 't' to "廿",
        'u' to "山", 'v' to "女", 'w' to "田", 'x' to "難", 'y' to "卜", 'z' to "重",
    )

    fun letters(): List<Row> = listOf(
        Row("qwertyuiop".mapIndexed { i, c -> Key(c.toString(), KeyKind.CHAR, c.toString(), hint = "${(i + 1) % 10}") }),
        Row("asdfghjkl".map { Key(it.toString(), KeyKind.CHAR, it.toString()) }),
        Row(
            listOf(
                Key("", KeyKind.SHIFT, weight = 1.3f),
                Key("z", KeyKind.CHAR, "z"), Key("x", KeyKind.CHAR, "x"),
                Key("c", KeyKind.CHAR, "c"), Key("v", KeyKind.CHAR, "v"),
                Key("b", KeyKind.CHAR, "b"), Key("n", KeyKind.CHAR, "n"),
                Key("m", KeyKind.CHAR, "m"),
                Key("", KeyKind.BACKSPACE, weight = 1.3f),
            ),
        ),
        Row(
            listOf(
                // Edge keys match the Enter key so the bottom row is symmetric.
                Key("123", KeyKind.SYMBOLS_TOGGLE, weight = 1.5f),
                Key(",", KeyKind.CHAR, ",", weight = 0.9f),
                Key("", KeyKind.LANG, weight = 0.9f),
                // Spacebar text comes from the mode label at draw time.
                Key("", KeyKind.SPACE, weight = 3.2f),
                Key(".", KeyKind.CHAR, ".", weight = 0.9f),
                Key("", KeyKind.ENTER, weight = 1.5f),
            ),
        ),
    )

    fun symbols(): List<Row> = listOf(
        Row("1234567890".map { Key(it.toString(), KeyKind.CHAR, it.toString()) }),
        // Gboard symbol page: 10 keys per row; row 3 keeps the 9-key shape
        // of the letters keyboard so pages stop jumping when toggled.
        // Displaced keys (straight quote, %, <, >, *) live on page two.
        Row("@#\$_&-+()/".map { Key(it.toString(), KeyKind.CHAR, it.toString()) }),
        Row(
            listOf(
                Key("=\\<", KeyKind.PAGE_TOGGLE, weight = 1.3f),
                Key("'", KeyKind.CHAR, "'"), Key("“", KeyKind.CHAR, "“"),
                Key("”", KeyKind.CHAR, "”"), Key(":", KeyKind.CHAR, ":"),
                Key(";", KeyKind.CHAR, ";"), Key("!", KeyKind.CHAR, "!"),
                Key("?", KeyKind.CHAR, "?"),
                Key("", KeyKind.BACKSPACE, weight = 1.3f),
            ),
        ),
        Row(
            listOf(
                Key("ABC", KeyKind.SYMBOLS_TOGGLE, weight = 1.5f),
                Key(",", KeyKind.CHAR, ",", weight = 0.9f),
                Key("", KeyKind.LANG, weight = 0.9f),
                Key("", KeyKind.SPACE, weight = 3.2f),
                Key(".", KeyKind.CHAR, ".", weight = 0.9f),
                Key("", KeyKind.ENTER, weight = 1.5f),
            ),
        ),
    )

    // Second symbols page, reached through the "=\<" key on page one; its
    // toggle reads "123" because it steps back to the numbers page.
    // Gboard shape: page nav arrows "<" ">" replace "," "." on the bottom
    // row; straight double quote is dropped (curly quotes cover both pages).
    fun symbolsExtra(): List<Row> = listOf(
        Row("~`|•√π÷×*§".map { Key(it.toString(), KeyKind.CHAR, it.toString()) }),
        Row("£¢€¥^°=「」\\".map { Key(it.toString(), KeyKind.CHAR, it.toString()) }),
        Row(
            listOf(
                Key("123", KeyKind.PAGE_TOGGLE, weight = 1.3f),
                Key("%", KeyKind.CHAR, "%"), Key("’", KeyKind.CHAR, "’"),
                Key("‘", KeyKind.CHAR, "‘"), Key("™", KeyKind.CHAR, "™"),
                Key("✓", KeyKind.CHAR, "✓"), Key("[", KeyKind.CHAR, "["),
                Key("]", KeyKind.CHAR, "]"),
                Key("", KeyKind.BACKSPACE, weight = 1.3f),
            ),
        ),
        Row(
            listOf(
                Key("ABC", KeyKind.SYMBOLS_TOGGLE, weight = 1.5f),
                Key("<", KeyKind.CHAR, "<", weight = 0.9f),
                Key("", KeyKind.LANG, weight = 0.9f),
                Key("", KeyKind.SPACE, weight = 3.2f),
                Key(">", KeyKind.CHAR, ">", weight = 0.9f),
                Key("", KeyKind.ENTER, weight = 1.5f),
            ),
        ),
    )
}
