package com.velvet.app.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class NetworkLossDetectorTest {

    @Test
    fun `returns true when device has no validated network`() {
        assertTrue(NetworkLossDetector.isNetworkLoss(hasValidatedNetwork = false, error = IOException("500 error")))
    }

    @Test
    fun `returns true when UnknownHostException is wrapped inside IOException`() {
        val wrapped = IOException("Stream resolve failed", UnknownHostException("aac.saavncdn.com"))
        assertTrue(NetworkLossDetector.isNetworkLoss(hasValidatedNetwork = true, error = wrapped))
    }

    @Test
    fun `returns false for online timeout or HTTP error when network is validated`() {
        assertFalse(NetworkLossDetector.isNetworkLoss(hasValidatedNetwork = true, error = SocketTimeoutException("read timed out")))
        assertFalse(NetworkLossDetector.isNetworkLoss(hasValidatedNetwork = true, error = IOException("HTTP 403 Forbidden")))
    }

    @Test
    fun `handles cyclic cause chains safely without hanging`() {
        val a = IOException("a")
        val b = IOException("b", a)
        a.initCause(b)
        assertFalse(NetworkLossDetector.isNetworkLoss(hasValidatedNetwork = true, error = a))
    }
}
