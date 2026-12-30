package com.velvet.app.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SameSourceRefreshPolicyTest {

    @Test
    fun `first 403 or 410 refreshes same source while second falls back`() {
        assertTrue(shouldRefreshSameSource(httpCode = 403, alreadyRefreshed = false))
        assertTrue(shouldRefreshSameSource(httpCode = 410, alreadyRefreshed = false))
        assertFalse(shouldRefreshSameSource(httpCode = 403, alreadyRefreshed = true))
        assertFalse(shouldRefreshSameSource(httpCode = 410, alreadyRefreshed = true))
        assertFalse(shouldRefreshSameSource(httpCode = 500, alreadyRefreshed = false))
        assertFalse(shouldRefreshSameSource(httpCode = null, alreadyRefreshed = false))
    }

    @Test
    fun `only evicts cached bytes when rendition actually changes`() {
        assertFalse(shouldEvictOnRefresh("js_abc_320", "js_abc_320"))
        assertFalse(shouldEvictOnRefresh(null, "js_abc_320"))
        assertFalse(shouldEvictOnRefresh("js_abc_320", null))
        assertTrue(shouldEvictOnRefresh("js_abc_320", "itag_251"))
    }
}
