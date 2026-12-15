package com.velvet.app.search

/**
 * Per-type, token-keyed LRU cache for search pages.
 *
 * Behaviour adapted from Spotube's `SearchRepository` (AGPL-3) — re-implemented, not copied.
 * Separate caches per type so one stale or failed page cannot poison the other sections, and the
 * pagination token is part of the key so page 2 never overwrites page 1.
 */
class SearchPageCache<T>(
    private val maxEntries: Int = 80,
) {
    private data class Key(val query: String, val token: String?)

    private val entries = object : LinkedHashMap<Key, List<T>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, List<T>>): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(query: String, token: String?): List<T>? = entries[Key(normalize(query), token)]

    @Synchronized
    fun put(query: String, token: String?, page: List<T>) {
        if (page.isEmpty()) return
        entries[Key(normalize(query), token)] = page
    }

    @Synchronized
    fun invalidate() = entries.clear()

    private fun normalize(query: String): String = query.trim().lowercase()
}
