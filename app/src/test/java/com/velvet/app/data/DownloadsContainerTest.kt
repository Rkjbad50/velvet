package com.velvet.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadsContainerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun acceptsMp4WebmOggFlacAndId3() {
        val mp4 = tmp.newFile("mp4").apply {
            writeBytes(byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte()))
        }
        val webm = tmp.newFile("webm").apply {
            writeBytes(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 1, 2, 3, 4, 5, 6, 7, 8))
        }
        val ogg = tmp.newFile("ogg").apply {
            writeBytes("OggS\u0000\u0002\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray())
        }
        val flac = tmp.newFile("flac").apply {
            writeBytes("fLaC\u0000\u0000\u0000\u0022\u0000\u0000\u0000\u0000".toByteArray())
        }
        val mp3 = tmp.newFile("mp3").apply {
            writeBytes("ID3\u0003\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray())
        }
        assertTrue(Downloads.isValidAudioContainer(mp4))
        assertTrue(Downloads.isValidAudioContainer(webm))
        assertTrue(Downloads.isValidAudioContainer(ogg))
        assertTrue(Downloads.isValidAudioContainer(flac))
        assertTrue(Downloads.isValidAudioContainer(mp3))
    }

    @Test
    fun rejectsHtmlJsonAndTinyFiles() {
        val html = tmp.newFile("html").apply { writeText("<html><body>403 Forbidden</body></html>") }
        val json = tmp.newFile("json").apply { writeText("{\"error\":\"forbidden\"}") }
        val tiny = tmp.newFile("tiny").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertFalse(Downloads.isValidAudioContainer(html))
        assertFalse(Downloads.isValidAudioContainer(json))
        assertFalse(Downloads.isValidAudioContainer(tiny))
    }
}
