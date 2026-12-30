package com.velvet.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class EnginePhase3Test {

    @Test
    fun `IOS_PRODUCER is tried before VISIONOS after Phase 2 measurements`() {
        assertEquals(listOf("IOS_PRODUCER", "VISIONOS"), EngineYouTubeClient.CLIENT_ORDER.map { it.name })
    }

    @Test
    fun `playNextAt inserts right after current song`() {
        assertEquals(0, EngineQueuePlan.playNextAt(size = 0, currentIndex = 0))
        assertEquals(1, EngineQueuePlan.playNextAt(size = 5, currentIndex = 0))
        assertEquals(3, EngineQueuePlan.playNextAt(size = 5, currentIndex = 2))
    }

    @Test
    fun `addToQueueAt inserts after existing User-added songs`() {
        val origins = listOf(
            EngineOrigin.Context, // 0 (current)
            EngineOrigin.User,    // 1
            EngineOrigin.User,    // 2
            EngineOrigin.Context, // 3
            EngineOrigin.Auto,    // 4
        )
        assertEquals(3, EngineQueuePlan.addToQueueAt(origins, currentIndex = 0))
        assertEquals(1, EngineQueuePlan.addToQueueAt(listOf(EngineOrigin.Context, EngineOrigin.Context), 0))
    }

    @Test
    fun `restAt inserts before Auto songs and after User songs`() {
        val origins = listOf(
            EngineOrigin.Context, // 0 (current)
            EngineOrigin.User,    // 1
            EngineOrigin.Context, // 2
            EngineOrigin.Auto,    // 3
            EngineOrigin.Auto,    // 4
        )
        assertEquals(3, EngineQueuePlan.restAt(origins, currentIndex = 0))
    }

    @Test
    fun `shuffleOrder keeps current song first and User songs next`() {
        val origins = listOf(
            EngineOrigin.Context, // 0
            EngineOrigin.Context, // 1 (current)
            EngineOrigin.User,    // 2
            EngineOrigin.User,    // 3
            EngineOrigin.Context, // 4
            EngineOrigin.Context, // 5
            EngineOrigin.Auto,    // 6
        )
        val order = EngineQueuePlan.shuffleOrder(origins.size, currentIndex = 1, origins = origins, random = Random(42))
        assertTrue(EngineQueuePlan.isPermutation(order, origins.size))
        assertEquals(1, order[0])
        assertEquals(2, order[1])
        assertEquals(3, order[2])
    }

    @Test
    fun `autoplay off pauses before first Auto item`() {
        assertTrue(EngineQueuePlan.shouldPauseForAutoplayOff(EngineOrigin.Auto, autoplayEnabled = false))
        assertFalse(EngineQueuePlan.shouldPauseForAutoplayOff(EngineOrigin.Auto, autoplayEnabled = true))
        assertFalse(EngineQueuePlan.shouldPauseForAutoplayOff(EngineOrigin.User, autoplayEnabled = false))
        assertFalse(EngineQueuePlan.shouldPauseForAutoplayOff(EngineOrigin.Context, autoplayEnabled = false))
    }

    @Test
    fun `EngineQueueStore round-trips queue with origins, position, shuffle order, and repeat`() {
        val tmp = File.createTempFile("velvet_engine_q_test", ".json")
        try {
            val store = EngineQueueStore(tmp)
            val q = EngineSavedQueue(
                items = listOf(
                    EngineSavedItem("id1", "Song 1", "Artist 1", 180L, origin = EngineOrigin.Context),
                    EngineSavedItem("id2", "Song 2", "Artist 2", 200L, origin = EngineOrigin.User),
                    EngineSavedItem("id3", "Song 3", "Artist 3", 210L, origin = EngineOrigin.Auto),
                ),
                index = 1,
                positionMs = 45_000L,
                shuffle = true,
                repeatMode = 2,
                shuffleOrder = listOf(1, 0, 2),
            )
            store.save(q)
            val loaded = store.read()
            assertNotNull(loaded)
            assertEquals(q, loaded)
            assertEquals(EngineOrigin.User, loaded!!.items[1].origin)
            assertEquals(listOf(1, 0, 2), loaded.validatedShuffleOrder()!!.toList())

            store.save(null)
            assertNull(store.read())
        } finally {
            tmp.delete()
        }
    }
}
