package com.velvet.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineSongKeyTest {

    @Test
    fun `builds and parses rendition-scoped cache keys`() {
        val key = EngineSongKey.build("abc12345678", "251", 3_145_728L)
        assertEquals("abc12345678|251|3145728", key)
        assertEquals(Triple("abc12345678", "251", 3_145_728L), EngineSongKey.parse(key))
        assertEquals("abc12345678", EngineSongKey.songIdOf(key))
        assertTrue(key.startsWith(EngineSongKey.prefix("abc12345678")))
    }

    @Test
    fun `sanitizes pipe characters and rejects malformed keys`() {
        val key = EngineSongKey.build("abc12345678", "aac|320", 123L)
        assertEquals("abc12345678|aac_320|123", key)
        assertNull(EngineSongKey.parse("invalid"))
        assertNull(EngineSongKey.parse("id|251|-5"))
    }
}
