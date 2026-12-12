package com.velvet.app.unit

import com.velvet.app.diagnostics.AutoplaySoakTester
import com.velvet.app.diagnostics.QueueHealthMonitor
import com.velvet.app.diagnostics.RefillFunnelRecord
import com.velvet.app.diagnostics.SessionIdentitySummary
import com.velvet.app.diagnostics.StageFunnelCounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SessionContextDiagnosticsTest {

    private val identity = SessionIdentitySummary(
        category = "devotional",
        categoryConfidence = 0.93,
        subcategory = "bhajan",
        format = "bhajan",
        deities = setOf("hanuman"),
        deityConfidence = 0.85,
        locked = true,
    )

    private val tierCounts = linkedMapOf("T1" to 2, "T2" to 1)

    private fun funnel() = RefillFunnelRecord(
        timestampMs = 1_000L,
        requestId = "r-session",
        mode = "SONG_RADIO",
        anchorId = "anchor",
        anchorTitle = "Hanuman Bhajan",
        decision = "APPENDED",
        decisionReason = "ok",
        latencyMs = 12L,
        queueAheadBefore = 0,
        queueAheadAfter = 3,
        totalFunnel = StageFunnelCounts("TOTAL", accepted = 3, appended = 3),
        rejectReasonCounts = mapOf("outside_session_identity" to 2),
        sessionIdentity = identity,
        acceptedTierCounts = tierCounts,
    )

    @Before
    fun reset() {
        QueueHealthMonitor.clearForTest()
    }

    @Test
    fun queueHealthShowsSessionCategoryConfidenceTiersAndOutsideRejects() {
        QueueHealthMonitor.recordRefillFunnel(funnel())

        val snapshot = QueueHealthMonitor.state.value
        assertEquals("devotional", snapshot.sessionVibe.identity.category)
        assertEquals(0.93, snapshot.sessionVibe.identity.categoryConfidence, 0.001)
        assertEquals(setOf("hanuman"), snapshot.sessionVibe.identity.deities)
        assertEquals(tierCounts, snapshot.sessionVibe.acceptedTierCounts)

        val plain = QueueHealthMonitor.formatPlainText()
        assertTrue(plain.contains("Session Identity: category=devotional conf=0.93 locked=true"))
        assertTrue(plain.contains("subcategory=bhajan format=bhajan deities=hanuman deityConf=0.85"))
        assertTrue(plain.contains("Accepted Tiers: T1=2, T2=1"))
        assertTrue(plain.contains("session_identity=2"))

        val funnelText = QueueHealthMonitor.formatLastFunnelsPlainText()
        assertTrue(funnelText.contains("sessionIdentity=category=devotional"))
        assertTrue(funnelText.contains("acceptedTiers=T1=2, T2=1"))
        assertTrue(funnelText.contains("outside_session_identity=2"))
    }

    @Test
    fun soakAveragesCarrySessionIdentityTiersAndOutsideRejects() {
        val averages = AutoplaySoakTester.computeFunnelAverages(listOf(funnel()))

        assertEquals("devotional", averages.sessionIdentity.category)
        assertEquals(0.93, averages.sessionIdentity.categoryConfidence, 0.001)
        assertEquals(tierCounts, averages.acceptedTierCounts)
        assertEquals(2, averages.outsideSessionRejects)
    }
}
