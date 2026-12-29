package com.velvet.app.unit

import com.velvet.app.playback.RenditionPin
import com.velvet.app.playback.StreamCacheKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamCacheKeysTest {
    @Test
    fun differentRenditionsGetDifferentKeys() {
        assertNotEquals(
            StreamCacheKeys.key("abc", "js_x_320"),
            StreamCacheKeys.key("abc", "251"),
        )
    }

    @Test
    fun renditionOfParsesMatchingV4KeyOnly() {
        val k = StreamCacheKeys.key("abc", "AAC 320K")
        assertEquals("AAC_320K", StreamCacheKeys.renditionOf(k, "abc"))
        assertNull(StreamCacheKeys.renditionOf(k, "other"))
        assertNull(StreamCacheKeys.renditionOf("v3:abc", "abc"))
    }

    @Test
    fun midStreamSwitchIsRejectedUntilRestart() {
        val pin = RenditionPin()
        assertTrue(pin.admit("abc", "js_x_320", 0))
        assertFalse(pin.admit("abc", "251", 65_536))
        assertFalse(pin.admit("abc", "251", 65_536))
        assertTrue(pin.admit("abc", "251", 0))
        assertTrue(pin.admit("abc", "251", 65_536))
    }
}
