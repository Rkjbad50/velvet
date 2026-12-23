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
    private val ttlMs: Long = 10L * 60L * 1_000L,
) {
    private data class Key(val query: String, val token: String?)
    private data class CachedPage<T>(val page: List<T>, val storedAtMs: Long)

    private val entries = object : LinkedHashMap<Key, CachedPage<T>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, CachedPage<T>>): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(query: String, token: String?): List<T>? {
        val key = Key(normalize(query), token)
        val cached = entries[key] ?: return null
        if (System.currentTimeMillis() - cached.storedAtMs > ttlMs) {
            entries.remove(key)
            return null
        }
        return cached.page
    }

    @Synchronized
    fun put(query: String, token: String?, page: List<T>) {
        if (page.isEmpty()) return
        entries[Key(normalize(query), token)] = CachedPage(page, System.currentTimeMillis())
    }

    @Synchronized
    fun invalidate() = entries.clear()

    private fun normalize(query: String): String = query.trim().lowercase()
}
