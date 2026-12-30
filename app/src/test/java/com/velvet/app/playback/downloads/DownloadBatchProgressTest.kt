package com.velvet.app.playback.downloads

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadBatchProgressTest {

    @Test
    fun `empty or unstarted batch returns indeterminate`() {
        assertEquals(-1, computeBatchProgressPercent(0, 0, emptyList()))
        assertEquals(-1, computeBatchProgressPercent(3, 3, emptyList()))
    }

    @Test
    fun `aggregates finished and in-flight songs accurately`() {
        // 4 total, 2 active (1 finished, wait: 4 - 2 = 2 finished), 2 running at 50% each => (2 + 1.0)/4 = 75%
        assertEquals(75, computeBatchProgressPercent(4, 2, listOf(0.5f, 0.5f)))
        // 2 total, 1 active at 0% => 1 finished / 2 = 50%
        assertEquals(50, computeBatchProgressPercent(2, 1, listOf(0f)))
        // 1 total, 0 active => 100%
        assertEquals(100, computeBatchProgressPercent(1, 0, emptyList()))
    }
}
