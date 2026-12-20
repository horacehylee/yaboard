package com.horace.yaboard

import android.content.Context

/** Longest-match OpenCC conversion, with phrase rules before characters. */
class TraditionalChinese private constructor(context: Context) {
    private class Node {
        val children = HashMap<Char, Node>()
        var replacement: String? = null
    }

    private val root = Node()

    init {
        for (asset in listOf("s2t-phrases.tsv", "s2t-chars.tsv")) {
            context.assets.open(asset).bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.isEmpty() || line.startsWith("#")) continue
                    val parts = line.split('\t', limit = 2)
                    if (parts.size == 2 && parts[0].isNotEmpty()) {
                        insert(parts[0], parts[1].substringBefore(' '))
                    }
                }
            }
        }
    }

    private fun insert(key: String, value: String) {
        var node = root
        for (char in key) node = node.children.getOrPut(char) { Node() }
        node.replacement = value
    }

    // Sherpa also emits English words; conversion only matters in CJK text.
    fun convert(input: String): String {
        if (!input.any { it.code in 0x3400..0x4DBF || it.code in 0x4E00..0x9FFF }) return input
        val output = StringBuilder(input.length)
        var index = 0
        while (index < input.length) {
            var node = root
            var matchedEnd = -1
            var replacement: String? = null
            var cursor = index
            while (cursor < input.length) {
                node = node.children[input[cursor]] ?: break
                node.replacement?.let {
                    matchedEnd = cursor + 1
                    replacement = it
                }
                cursor++
            }
            if (replacement == null) {
                output.append(input[index])
                index++
            } else {
                output.append(replacement)
                index = matchedEnd
            }
        }
        return output.toString()
    }

    companion object {
        @Volatile private var instance: TraditionalChinese? = null

        fun get(context: Context): TraditionalChinese =
            instance ?: synchronized(this) {
                instance ?: TraditionalChinese(context.applicationContext).also { instance = it }
            }
    }
}
