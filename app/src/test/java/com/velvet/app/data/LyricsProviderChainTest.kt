package com.velvet.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class LyricsProviderChainTest {

    private val song = Song(id = "vid1", title = "Kesariya", artist = "Arijit Singh")
    private val found = Lyrics.Result(listOf(Lyrics.Line(1000L, "Hello")), "Hello")

    @Test
    fun `first provider hit skips fallback`() {
        var secondCalled = false
        val chain = LyricsProviderChain(
            providers = listOf(
                object : LyricsProvider {
                    override val id = "lrclib"
                    override fun fetch(song: Song) = found
                },
                object : LyricsProvider {
                    override val id = "backup"
                    override fun fetch(song: Song): Lyrics.Result? {
                        secondCalled = true
                        return null
                    }
                },
            ),
        )
        assertEquals(found, chain.find(song))
        assertEquals(false, secondCalled)
    }

    @Test
    fun `falls back on null or io error`() {
        val chain = LyricsProviderChain(
            providers = listOf(
                object : LyricsProvider {
                    override val id = "lrclib"
                    override fun fetch(song: Song): Lyrics.Result? = throw IOException("offline")
                },
                object : LyricsProvider {
                    override val id = "backup"
                    override fun fetch(song: Song) = found
                },
            ),
        )
        assertEquals(found, chain.find(song))
    }

    @Test
    fun `timeout skips slow provider and hits backup`() {
        val chain = LyricsProviderChain(
            providers = listOf(
                object : LyricsProvider {
                    override val id = "slow"
                    override fun fetch(song: Song): Lyrics.Result? {
                        Thread.sleep(600L)
                        return null
                    }
                },
                object : LyricsProvider {
                    override val id = "fast"
                    override fun fetch(song: Song) = found
                },
            ),
            perProviderTimeoutMs = 150L,
        )
        assertEquals(found, chain.find(song))
    }

    @Test
    fun `confirmed miss is cached while pure error throws`() {
        var calls = 0
        val missChain = LyricsProviderChain(
            providers = listOf(
                object : LyricsProvider {
                    override val id = "lrclib"
                    override fun fetch(song: Song): Lyrics.Result? {
                        calls++
                        return null
                    }
                },
            ),
        )
        assertNull(missChain.find(song))
        assertNull(missChain.find(song))
        assertEquals(1, calls)

        val errChain = LyricsProviderChain(
            providers = listOf(
                object : LyricsProvider {
                    override val id = "lrclib"
                    override fun fetch(song: Song): Lyrics.Result? = throw IOException("down")
                },
            ),
        )
        var threw = false
        try {
            errChain.find(song)
        } catch (_: IOException) {
            threw = true
        }
        assertEquals(true, threw)
    }
}
