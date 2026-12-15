package com.velvet.app.search

import kotlin.math.ln

/** One searchable field of a result, with how much it should count. */
data class TextField(val text: String, val weight: Double)

/**
 * BM25F text relevance over field-weighted documents.
 *
 * The existing `SearchIndex.score()` answers "does the query appear in the title, and roughly
 * where" — it has no notion of *how rare* a term is, so for the query "Kesariya" every result that
 * contains the word looks equally good, and for "Arijit Singh" the artist field and the title field
 * count the same. BM25F fixes both:
 *
 * - **IDF**: a term that appears in every candidate (a word like "song", "video", "full") stops
 *   carrying weight. This is computed *per query against the actual candidate set*, so no global
 *   corpus or training pass is needed.
 * - **Field weights**: title > artist > album, so an exact title match beats a track that merely
 *   has the artist in its subtitle.
 * - **Saturation**: the 20th mention of a term adds almost nothing over the 3rd, which kills
 *   keyword-stuffed re-uploads ("Kesariya Kesariya Kesariya full song").
 * - **Length normalisation**: a short exact title is not punished for being short, and a
 *   90-character junk title is not rewarded for being long.
 *
 * On top of BM25F, partial and fuzzy token matches are worth less than exact ones, which gives
 * typo tolerance ("kesariy", "kesaria") without letting garbage in.
 */
object SearchTextModel {

    private const val K1 = 1.2
    private const val B = 0.75
    private const val PREFIX_WEIGHT = 0.70
    private const val FUZZY_WEIGHT = 0.55
    private const val MAX_PREFIX_HITS = 2
    private const val MAX_FUZZY_HITS = 1
    private const val MIN_PREFIX_LEN = 3
    private const val MIN_FUZZY_LEN = 5
    /**
     * "The highest-weight field IS the query" is the strongest signal a text model can observe,
     * and BM25's saturation deliberately hides it (three repeats in a junk title out-score one
     * clean title). This restores it without letting repetition help anything else.
     */
    private const val EXACT_FIELD_BOOST = 1.35

    /**
     * Scores every document against [query] and returns values normalised to 0..1 (best = 1.0).
     * The scores are only meaningful *relative to each other within one call*, which is exactly
     * what the fusion stage needs.
     */
    fun score(query: String, documents: List<List<TextField>>): List<Double> {
        if (documents.isEmpty()) return emptyList()
        val queryTokens = tokens(query).distinct()
        if (queryTokens.isEmpty()) return List(documents.size) { 0.0 }

        val docTokenLists = documents.map { fields ->
            fields.map { field -> tokens(field.text) }
        }
        val docLengths = documents.indices.map { index ->
            var length = 0.0
            documents[index].forEachIndexed { fieldIndex, field ->
                length += field.weight * docTokenLists[index][fieldIndex].size
            }
            length
        }
        val averageLength = docLengths.average().takeIf { it > 0.0 } ?: 1.0
        val docCount = documents.size.toDouble()
        val queryKey = queryTokens.joinToString(" ")
        val exactFieldHits = BooleanArray(documents.size)
        for (index in documents.indices) {
            val primaryField = documents[index].indices.maxByOrNull { documents[index][it].weight } ?: -1
            exactFieldHits[index] = primaryField >= 0 &&
                docTokenLists[index][primaryField].joinToString(" ") == queryKey
        }

        // Weighted term frequency per (document, query token), then IDF over the candidate set.
        val termFrequencies = ArrayList<DoubleArray>(documents.size)
        for (index in documents.indices) {
            val perTerm = DoubleArray(queryTokens.size)
            for ((termIndex, term) in queryTokens.withIndex()) {
                var weighted = 0.0
                documents[index].forEachIndexed { fieldIndex, field ->
                    val fieldTokens = docTokenLists[index][fieldIndex]
                    if (fieldTokens.isEmpty()) return@forEachIndexed
                    weighted += field.weight * matchWeight(term, fieldTokens)
                }
                perTerm[termIndex] = weighted
            }
            termFrequencies.add(perTerm)
        }

        val idf = DoubleArray(queryTokens.size)
        for (termIndex in queryTokens.indices) {
            var docFreq = 0
            for (index in documents.indices) {
                if (termFrequencies[index][termIndex] > 0.0) docFreq += 1
            }
            idf[termIndex] = ln(1.0 + (docCount - docFreq + 0.5) / (docFreq + 0.5))
        }

        val raw = DoubleArray(documents.size)
        for (index in documents.indices) {
            val lengthNorm = 1.0 - B + B * (docLengths[index] / averageLength)
            var total = 0.0
            for (termIndex in queryTokens.indices) {
                val tf = termFrequencies[index][termIndex]
                if (tf <= 0.0) continue
                total += idf[termIndex] * (tf * (K1 + 1.0)) / (tf + K1 * lengthNorm)
            }
            raw[index] = if (exactFieldHits[index]) total * EXACT_FIELD_BOOST else total
        }

        val max = raw.maxOrNull() ?: 0.0
        if (max <= 0.0) return List(documents.size) { 0.0 }
        return raw.map { (it / max).coerceIn(0.0, 1.0) }
    }

    /**
     * How strongly one query token is present in one field's token list.
     *
     * Exact occurrences count fully and saturate at three (BM25 handles the rest); prefix-only
     * matches and edit-distance-1 matches are capped and discounted so they can never outrank an
     * exact hit.
     */
    private fun matchWeight(queryToken: String, fieldTokens: List<String>): Double {
        var exact = 0
        var prefix = 0
        var fuzzy = 0
        for (token in fieldTokens) {
            when {
                token == queryToken -> exact += 1
                queryToken.length >= MIN_PREFIX_LEN && token.length > queryToken.length &&
                    token.startsWith(queryToken) -> prefix += 1
                queryToken.length >= MIN_FUZZY_LEN && token.length >= MIN_FUZZY_LEN &&
                    !token.startsWith(queryToken) && withinOneEdit(queryToken, token) -> fuzzy += 1
            }
        }
        if (exact > 0) return minOf(exact, 3).toDouble()
        if (prefix > 0) return PREFIX_WEIGHT * minOf(prefix, MAX_PREFIX_HITS)
        if (fuzzy > 0) return FUZZY_WEIGHT * minOf(fuzzy, MAX_FUZZY_HITS)
        return 0.0
    }

    /**
     * Lowercase word tokens. Keeps Devanagari, Tamil, Telugu and other Indic scripts intact:
     * their vowel signs are combining marks, not letters, so `isLetterOrDigit` alone would split
     * "श्री" into "श" and "र".
     */
    fun tokens(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<String>(8)
        val current = StringBuilder(24)
        for (ch in text) {
            if (isWordChar(ch)) {
                current.append(ch.lowercaseChar())
            } else if (current.isNotEmpty()) {
                out.add(current.toString())
                current.setLength(0)
            }
        }
        if (current.isNotEmpty()) out.add(current.toString())
        return out
    }

    private fun isWordChar(ch: Char): Boolean {
        if (ch.isLetterOrDigit()) return true
        return when (Character.getType(ch)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            -> true
            else -> false
        }
    }

    /** Bounded Levenshtein: true when the edit distance is at most 1. */
    fun withinOneEdit(a: String, b: String): Boolean {
        if (a == b) return true
        val lengthDelta = a.length - b.length
        if (lengthDelta > 1 || lengthDelta < -1) return false
        val shorter = if (a.length <= b.length) a else b
        val longer = if (a.length <= b.length) b else a
        var i = 0
        var j = 0
        var edits = 0
        while (i < shorter.length && j < longer.length) {
            if (shorter[i] == longer[j]) {
                i += 1
                j += 1
                continue
            }
            edits += 1
            if (edits > 1) return false
            if (shorter.length == longer.length) {
                i += 1
                j += 1
            } else {
                j += 1
            }
        }
        return true
    }

}
