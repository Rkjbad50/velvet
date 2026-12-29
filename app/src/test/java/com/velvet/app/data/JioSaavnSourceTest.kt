package com.velvet.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class JioSaavnSourceTest {

    private fun encryptSample(url: String): String {
        val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec("38346591".toByteArray(Charsets.UTF_8), "DES"))
        return Base64.getEncoder().encodeToString(cipher.doFinal(url.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun decryptsMediaUrlAndUpgradesBitrate() {
        val raw = "https://aac.saavncdn.com/123/abc_96.mp4"
        val decrypted = JioSaavnSource.decryptMediaUrl(encryptSample(raw))
        assertEquals(raw, decrypted)
        assertEquals("https://aac.saavncdn.com/123/abc_320.mp4", JioSaavnSource.applyBitrate(decrypted!!, 320))
        assertEquals("https://aac.saavncdn.com/123/abc_160.mp4", JioSaavnSource.applyBitrate(decrypted, 160))
    }

    @Test
    fun strictMatcherRejectsRemixAndWrongDuration() {
        val enc = encryptSample("https://aac.saavncdn.com/123/exact_96.mp4")
        val json = """
            {
              "results": [
                {
                  "id": "r1",
                  "title": "Kesariya (Remix)",
                  "more_info": { "duration": "268", "320kbps": "true", "encrypted_media_url": "$enc",
                    "artistMap": { "primary_artists": [{ "name": "Arijit Singh" }] } }
                },
                {
                  "id": "d1",
                  "title": "Kesariya",
                  "more_info": { "duration": "120", "320kbps": "true", "encrypted_media_url": "$enc",
                    "artistMap": { "primary_artists": [{ "name": "Arijit Singh" }] } }
                }
              ]
            }
        """.trimIndent()
        assertNull(JioSaavnSource.findBestMatch(json, "Kesariya", "Arijit Singh", 268))
    }

    @Test
    fun strictMatcherAcceptsExactTrack() {
        val enc = encryptSample("https://aac.saavncdn.com/123/exact_96.mp4")
        val json = """
            {
              "results": [
                {
                  "id": "ok1",
                  "title": "Kesariya (From \"Brahmastra\")",
                  "more_info": { "duration": "268", "320kbps": "true", "encrypted_media_url": "$enc",
                    "artistMap": { "primary_artists": [{ "name": "Pritam" }, { "name": "Arijit Singh" }] } }
                }
              ]
            }
        """.trimIndent()
        val match = JioSaavnSource.findBestMatch(json, "Kesariya", "Arijit Singh - Topic", 268)
        assertNotNull(match)
        assertEquals("ok1", match!!.id)
        assertTrue(match.has320)
    }

    @Test
    fun liveJioSaavnResolveReturns320kUrl() {
        val resolved = JioSaavnSource.resolve(
            videoId = "BddP6PYo2gs",
            title = "Kesariya",
            artist = "Arijit Singh",
            durationSec = 268,
        )
        assertNotNull("Expected live JioSaavn match for Kesariya", resolved)
        assertEquals("JIOSAAVN", resolved!!.clientId)
        assertEquals("AAC 320K", resolved.quality)
        assertTrue(resolved.url.startsWith("https://"))
        assertTrue(resolved.url.endsWith("_320.mp4"))
    }

    @Test
    fun retriesOnceOnIoException() {
        val attempts = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val n = attempts.incrementAndGet()
                if (n == 1) throw IOException("simulated transient failure")
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"results":[]}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val result = JioSaavnSource.resolve(
            videoId = "retry_test_unique_${System.nanoTime()}",
            title = "Retry Test Song",
            artist = "Test Artist",
            durationSec = 200,
            httpClient = client,
        )
        assertNull(result)
        assertEquals(2, attempts.get())
    }
}
