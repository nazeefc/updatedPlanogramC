package com.impulse.tamimi.tamimimerchandising.compliance

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Text side of the matching: compares the SKU name (with its grams / ml) with noisy OCR text.
 * Pure Kotlin, unit-tested.
 *
 *  - tokens(): lower-case words of 3+ letters, without filler words and pack-count noise.
 *  - nameScore(): share of the SKU name found in the OCR text, each word matched fuzzily
 *    (OCR reads "Caimil" for "Ecomil"); the brand (first word) counts double.
 *  - sizes(): pack sizes in grams / ml from "375G", "12/375G", "1L", "946 ml", "1.5 ltr".
 *  - brandWords() + lineShare(): same brand, and how many of the SKU's product words (oat, almond,
 *    barista ...) the OCR shows -> used to call a different variant of a planned SKU PARTIAL.
 */
object TextMatch {

    /** Size normalised to grams ("g") or millilitres ("ml"). */
    data class Size(val amount: Double, val unit: String) {
        fun sameAs(o: Size) = unit == o.unit && abs(amount - o.amount) <= max(1.0, amount * 0.02)
    }

    private val SIZE = Regex("""(\d+(?:[.,]\d+)?)\s*(kg|gms|gm|gr|g|ml|ltr|lt|cl|l)(?![a-z])""", RegexOption.IGNORE_CASE)

    private val STOP = setOf(
        "the", "and", "with", "for", "new", "free", "pack", "value", "per", "pcs", "piece", "pieces",
        "gm", "gms", "ml", "ltr", "kg", "w/o", "wo",
    )

    fun normalize(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim().replace(Regex("\\s+"), " ")

    fun tokens(text: String): List<String> =
        normalize(SIZE.replace(text, " "))
            .split(' ')
            .filter { it.length >= 3 && it.any(Char::isLetter) && it !in STOP }

    /** Arabic-Indic (U+0660..) and Persian (U+06F0..) digits to 0-9, so "٣٧٥g" reads as 375g. */
    private fun asciiDigits(s: String): String = buildString(s.length) {
        for (c in s) append(
            when (c) {
                in '٠'..'٩' -> '0' + (c - '٠')
                in '۰'..'۹' -> '0' + (c - '۰')
                else -> c
            }
        )
    }

    fun sizes(text: String): Set<Size> = SIZE.findAll(asciiDigits(text)).mapNotNull { m ->
        val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
        when (m.groupValues[2].lowercase()) {
            "kg" -> Size(v * 1000, "g")
            "g", "gm", "gms", "gr" -> Size(v, "g")
            "l", "lt", "ltr" -> Size(v * 1000, "ml")
            "cl" -> Size(v * 10, "ml")
            else -> Size(v, "ml")
        }
    }.toSet()

    /** Levenshtein similarity 0..1. */
    fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return 1.0 - prev[b.length].toDouble() / max(a.length, b.length)
    }

    /** Best fuzzy match of one word against the OCR words (also tries OCR words glued together). */
    fun bestWordMatch(word: String, ocrWords: List<String>): Double {
        var best = 0.0
        for (w in ocrWords) {
            best = max(best, similarity(word, w))
            // OCR often keeps only part of a word: "HEALT" for "health"
            if (w.length >= 4 && (word.startsWith(w) || word.endsWith(w))) best = max(best, 0.85)
        }
        val glued = ocrWords.joinToString("")
        if (word.length >= 4 && glued.contains(word)) best = max(best, 0.95)
        return best
    }

    /**
     * Share (0..1) of the SKU name words found in the OCR text. Brand (first word) weighs 2.
     * A word counts when its fuzzy similarity is >= minWord.
     */
    fun nameScore(skuName: String, ocrText: String, minWord: Double = 0.75): Double {
        val name = tokens(skuName)
        if (name.isEmpty()) return 0.0
        val ocr = tokens(ocrText)
        if (ocr.isEmpty()) return 0.0
        var got = 0.0
        var all = 0.0
        name.forEachIndexed { i, w ->
            val weight = if (i == 0) 2.0 else 1.0
            all += weight
            val s = bestWordMatch(w, ocr)
            if (s >= minWord) got += weight * s
        }
        return got / all
    }

    fun brand(skuName: String): String? = tokens(skuName).firstOrNull()

    /** true = OCR read a size and none of them equals the SKU size; false = agrees or nothing to compare. */
    fun sizeMismatch(skuName: String, ocrText: String): Boolean {
        val want = sizes(skuName)
        val seen = sizes(ocrText)
        if (want.isEmpty() || seen.isEmpty()) return false
        return seen.none { s -> want.any { it.sameAs(s) } }
    }

    /**
     * Brand words of each SKU name: the leading words shared by every SKU of the list that starts with the
     * same first word ("rude health" for Rude Health Coconut / Almond / Cashew, "alpro" for the Alpro range).
     * A brand with a single SKU in the list gets its first word only.
     */
    fun brandWords(skuNames: List<String>): Map<String, List<String>> {
        val byFirst = skuNames.groupBy { tokens(it).firstOrNull() ?: "" }
        return skuNames.associateWith { name ->
            val t = tokens(name)
            val group = byFirst[t.firstOrNull() ?: ""].orEmpty().map { tokens(it) }
            if (t.isEmpty() || group.size < 2) t.take(1)
            else t.indices.takeWhile { i -> group.all { it.getOrNull(i) == t[i] } }.map { t[it] }.ifEmpty { t.take(1) }
        }
    }

    /**
     * 0 when the brand words are not all in the OCR text; otherwise the share of the SKU's other words
     * ("line" words: oat, almond, barista, unsweetened ...) found in it.
     * "Alpro Oat Unsweetened" vs OCR "alpro creamy oat" -> 0.5.
     */
    fun lineShare(skuName: String, ocrText: String, brand: List<String>, minWord: Double = 0.8): Double {
        val ocr = tokens(ocrText)
        if (ocr.isEmpty() || brand.isEmpty() || brand.any { bestWordMatch(it, ocr) < minWord }) return 0.0
        val line = tokens(skuName).drop(brand.size)
        if (line.isEmpty()) return 0.0
        return line.count { bestWordMatch(it, ocr) >= minWord }.toDouble() / line.size
    }

    /** Short label for an unknown product from its OCR text: the first few real words. */
    fun label(ocrText: String, words: Int = 4): String =
        tokens(ocrText).take(words).joinToString(" ") { it.replaceFirstChar(Char::uppercase) }.ifEmpty { "Unrecognised product" }
}
