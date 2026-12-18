package com.velvet.app.unit

import com.velvet.app.playback.QueueExoAdapter
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueExoAdapterDeltaTest {

    @Test
    fun commonPrefixLength_handlesAppendTruncateMiddleEmptyAndSame() {
        val base = listOf("a", "b", "c")

        // Append: keep all 3, only add new tail
        assertEquals(3, QueueExoAdapter.commonPrefixLength(base, listOf("a", "b", "c", "d", "e")))

        // Truncate: keep prefix 2, remove last 1
        assertEquals(2, QueueExoAdapter.commonPrefixLength(base, listOf("a", "b")))

        // Middle change: diverge at index 1
        assertEquals(1, QueueExoAdapter.commonPrefixLength(base, listOf("a", "x", "c")))

        // Empty
        assertEquals(0, QueueExoAdapter.commonPrefixLength(base, emptyList()))
        assertEquals(0, QueueExoAdapter.commonPrefixLength(emptyList(), base))

        // Same list
        assertEquals(3, QueueExoAdapter.commonPrefixLength(base, listOf("a", "b", "c")))
    }
}
