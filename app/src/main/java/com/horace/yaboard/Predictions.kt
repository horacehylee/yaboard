package com.horace.yaboard

// Next-character predictions after a committed word. Hand-curated for the
// most common Cantonese words, with a generic fallback list.
object Predictions {
    private val bigrams = mapOf(
        "你" to listOf("哋", "好", "係", "唔", "嘅", "講", "話", "睇"),
        "我" to listOf("哋", "係", "唔", "嘅", "諗", "講", "去"),
        "佢" to listOf("哋", "係", "唔", "講", "話"),
        "好" to listOf("嘅", "呀", "喇", "唔", "快", "耐"),
        "唔" to listOf("係", "好", "該", "知", "想"),
        "係" to listOf("咪", "咁", "喺", "唔"),
        "多" to listOf("謝"),
        "唔該" to listOf("嗮"),
        "多謝" to listOf("晒", "再見"),
        "再" to listOf("見"),
        "食" to listOf("飯", "嘢", "晏"),
        "飲" to listOf("茶", "水"),
        "行" to listOf("開", "去"),
        "開" to listOf("工", "心", "門"),
        "收" to listOf("工", "到"),
        "返" to listOf("工", "屋企"),
        "去" to listOf("邊", "街", "屋企"),
        "點" to listOf("解", "樣"),
        "早" to listOf("安", "上"),
        "睇" to listOf("到", "書", "戲"),
        "講" to listOf("嘢", "話"),
        "落" to listOf("雨", "嚟"),
    )

    private val fallback = listOf(
        "係", "唔", "好", "嘅", "喺", "咁", "你", "我", "佢",
        "嘢", "話", "睇", "諗", "講", "食", "飲", "行", "開", "收",
    )

    fun forWord(word: String): List<String> =
        bigrams[word] ?: bigrams[word.takeLast(1)] ?: fallback
}
