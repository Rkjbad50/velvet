package com.velvet.app.unit

import com.velvet.app.data.BackupCodec
import com.velvet.app.data.EqSettings
import com.velvet.app.data.LanguageLocaleConfig
import com.velvet.app.data.Library
import com.velvet.app.data.LibraryActionHook
import com.velvet.app.data.LibraryData
import com.velvet.app.data.LibraryStore
import com.velvet.app.data.LoadResult
import com.velvet.app.data.PlaybackContext
import com.velvet.app.data.RecentType
import com.velvet.app.data.Song
import com.velvet.app.data.charts.ChartCountries
import com.velvet.app.playback.HealingDecision
import com.velvet.app.playback.PlaybackErrorCategory
import com.velvet.app.playback.PlaybackHealingLadder
import com.velvet.app.playback.QueueItem
import com.velvet.app.playback.QueueManager
import com.velvet.app.playback.QueueSourceType
import com.velvet.app.playback.QueueState
import com.velvet.app.ui.ManualUpdateOutcome
import com.velvet.app.ui.SeekbarMath
import com.velvet.app.ui.VelvetAccents
import com.velvet.app.ui.VersionTapCounter
import com.velvet.app.ui.VersionTapEvent
import com.velvet.app.ui.buildDiagnosticsReportText
import com.velvet.app.ui.getFontFamily
import com.velvet.app.ui.resolveManualUpdateOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * End-to-end verification of every Settings option (Appearance, Playback, Backup, Storage, About)
 * and clean Developer Options behavior.
 */
class SettingsVerificationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun allSettingsOptionsPersistCleanlyAcrossSaveAndReload() {
        val library = Library(tmp.root)

        library.setDarkTheme(false)
        library.setAccentColor("SUNSET")
        library.setFontPreference("SPACE_GROTESK")
        library.setSeekbarStyle("DOT_MATRIX")
        library.setShowPulseWave(false)
        library.setPulseVisualizerStyle("NEON_RIPPLE")
        library.setMusicLanguages(listOf("Hindi", "Punjabi", "English"))
        library.setCountry("jp") // normalizes lowercase -> JP
        library.setAutoplay(false)
        library.setAllowMixedLanguagesInAutoplay(true)
        library.setSelfHealing(false)
        library.setDataSaver(true) // Hi-Res audio OFF
        library.setAutoLyrics(false)
        library.setAutoBackup(false)
        library.setAutoUpdateCheck(false)
        library.setDeveloperOptions(true)
        library.flushBlocking()

        val reloaded = (LibraryStore(tmp.root).load() as LoadResult.Loaded).data
        assertFalse(reloaded.isDarkTheme)
        assertEquals("SUNSET", reloaded.accentColor)
        assertEquals("SPACE_GROTESK", reloaded.fontPreference)
        assertEquals("DOT_MATRIX", reloaded.seekbarStyle)
        assertFalse(reloaded.showPulseWave)
        assertEquals("NEON_RIPPLE", reloaded.pulseVisualizerStyle)
        assertEquals(listOf("Hindi", "Punjabi", "English"), reloaded.musicLanguages)
        assertEquals("JP", reloaded.country)
        assertFalse(reloaded.autoplay)
        assertTrue(reloaded.allowMixedLanguagesInAutoplay)
        assertFalse(reloaded.selfHealingEnabled)
        assertTrue(reloaded.dataSaver)
        assertFalse(reloaded.autoLyrics)
        assertFalse(reloaded.autoBackup)
        assertFalse(reloaded.autoUpdateCheck)
        assertTrue(reloaded.developerOptionsUnlocked)
    }

    @Test
    fun allThemeAccentsFontsSeekbarsCountriesAndLanguagesResolveCorrectly() {
        // Every accent swatch resolves distinct dark & light colors
        assertEquals(10, VelvetAccents.available.size)
        VelvetAccents.available.forEach { (name, _) ->
            val darkColor = VelvetAccents.colorFor(name, dark = true)
            val lightColor = VelvetAccents.colorFor(name, dark = false)
            assertNotEquals("Accent $name should resolve non-unspecified dark color", androidx.compose.ui.graphics.Color.Unspecified, darkColor)
            assertNotEquals("Accent $name should resolve non-unspecified light color", androidx.compose.ui.graphics.Color.Unspecified, lightColor)
        }

        // Every Settings font preference maps cleanly without exception
        listOf("SYSTEM", "SPACE_GROTESK", "SOURCE_SERIF", "MONOSPACE", "COOL_JAZZ", "CHOCO_COOKY", "ROSEMARY")
            .forEach { font -> getFontFamily(font) }

        // Seekbar math handles valid & boundary positions
        assertEquals(0.5f, SeekbarMath.fractionForPosition(90_000L, 180_000L), 0.001f)
        assertEquals(90_000L, SeekbarMath.positionForFraction(0.5f, 180_000L))
        assertEquals(0f, SeekbarMath.fractionForPosition(1000L, 0L), 0.001f)

        // Chart countries normalize and fallback cleanly
        assertEquals("US", ChartCountries.normalize("us"))
        assertEquals("IN", ChartCountries.normalize("ZZ_INVALID", fallback = "IN"))
        assertTrue(ChartCountries.OPTIONS.any { it.first == "IN" } && ChartCountries.OPTIONS.any { it.first == "US" })

        // Selected music languages resolve non-empty locale config
        val localeCfg = LanguageLocaleConfig.fromSelectedLanguages(listOf("Hindi", "English"))
        assertTrue(localeCfg.hl.isNotBlank())
        assertTrue(localeCfg.gl.isNotBlank())
    }

    @Test
    fun autoplayToggleOffRemovesUpcomingAutoSuggestedTracksWhileKeepingUserQueue() {
        val currentSong = Song("cur", "Now Playing", "Artist A", 200)
        val contextSong = Song("ctx", "Album Next", "Artist A", 210)
        val manualSong = Song("usr", "Queued By User", "Artist B", 190)
        val autoSong1 = Song("auto1", "Autoplay Track 1", "Artist C", 205)
        val autoSong2 = Song("auto2", "Autoplay Track 2", "Artist D", 215)

        val initialState = QueueState(
            sourceList = listOf(
                QueueItem(currentSong, sourceType = QueueSourceType.CONTEXT),
                QueueItem(contextSong, sourceType = QueueSourceType.CONTEXT),
                QueueItem(autoSong1, sourceType = QueueSourceType.AUTO_SUGGESTED),
                QueueItem(autoSong2, isSmartRecommended = true, sourceType = QueueSourceType.AUTO_SUGGESTED),
            ),
            current = QueueItem(currentSong, sourceType = QueueSourceType.CONTEXT),
            userQueue = listOf(QueueItem(manualSong, sourceType = QueueSourceType.USER_MANUAL)),
            upNext = listOf(
                QueueItem(contextSong, sourceType = QueueSourceType.CONTEXT),
                QueueItem(autoSong1, sourceType = QueueSourceType.AUTO_SUGGESTED),
                QueueItem(autoSong2, isSmartRecommended = true, sourceType = QueueSourceType.AUTO_SUGGESTED),
            ),
            autoplayOn = true,
        )

        val (clearedState, removedCount) = QueueManager.clearAutoSuggestedUpcoming(initialState)
        assertEquals(2, removedCount)
        assertEquals(listOf("ctx"), clearedState.upNext.map { it.song.id })
        assertEquals(listOf("usr"), clearedState.userQueue.map { it.song.id })
        assertEquals(listOf("cur", "ctx"), clearedState.sourceList.map { it.song.id })
    }

    @Test
    fun selfHealingSettingControlsFailureRecoveryDecisions() {
        val noOpDiagnostics = object : com.velvet.app.playback.HealingDiagnostics {
            override fun log(tag: String, message: String) {}
            override fun recordError(error: Throwable, videoId: String?, host: String?, customErrorCodeName: String?) {}
        }
        val disabledLadder = PlaybackHealingLadder(
            selfHealingEnabled = false,
            diagnostics = noOpDiagnostics,
        )
        assertEquals(
            HealingDecision.NoAction,
            disabledLadder.handleFailure("vid1", PlaybackErrorCategory.TRANSIENT_IO),
        )

        val enabledLadder = PlaybackHealingLadder(
            selfHealingEnabled = true,
            diagnostics = noOpDiagnostics,
        )
        assertTrue(
            enabledLadder.handleFailure("vid1", PlaybackErrorCategory.TRANSIENT_IO) is HealingDecision.RetryTransient,
        )
    }

    @Test
    fun storageClearActionsAndBackupRoundTripWorkEndToEnd() {
        val library = Library(tmp.root)
        val hooks = mutableListOf<LibraryActionHook>()
        library.onRecommendationAction = { hooks += it }

        val s1 = Song("id1", "Track 1", "Artist 1", 180)
        library.addRecent(s1)
        library.addContextRecent(PlaybackContext(id = "pl1", type = RecentType.LOCAL_PLAYLIST, title = "Fav", subtitle = "", artworkUrl = null))
        library.addSearch("90s evergreen")
        library.updateEq { it.copy(ultra = true, bass = 600) }
        library.setSeekbarStyle("WIDE")
        library.setPulseVisualizerStyle("BEAT_BARS")
        library.setDarkTheme(false)

        assertTrue(library.data.value.recent.isNotEmpty())
        assertTrue(library.data.value.contextRecents.isNotEmpty())
        assertTrue(library.data.value.searches.isNotEmpty())

        library.clearRecent()
        library.clearContextRecents()
        assertTrue(library.data.value.recent.isEmpty())
        assertTrue(library.data.value.contextRecents.isEmpty())

        library.clearSearches()
        assertTrue(library.data.value.searches.isEmpty())
        assertTrue(hooks.contains(LibraryActionHook.SearchesCleared))

        library.clearListenEvents()
        assertTrue(hooks.contains(LibraryActionHook.ListenEventsCleared))

        // Backup codec preserves all user settings & EqSettings cleanly
        val encoded = BackupCodec.encode(library.data.value)
        val decoded = BackupCodec.decode(encoded)
        assertEquals(EqSettings(ultra = true, bass = 600), decoded.eq)
        assertEquals("WIDE", decoded.seekbarStyle)
        assertEquals("BEAT_BARS", decoded.pulseVisualizerStyle)
        assertFalse(decoded.isDarkTheme)
    }

    @Test
    fun aboutVersionTapUnlocksDeveloperOptionsAndSupportReportIsClean() {
        val counter = VersionTapCounter(idleTimeoutMs = 2000L, requiredTaps = 7)
        var t = 100L
        repeat(6) {
            counter.onVersionTapped(t, isAlreadyUnlocked = false)
            t += 100L
        }
        assertEquals(VersionTapEvent.Unlocked, counter.onVersionTapped(t, isAlreadyUnlocked = false))

        val outcome = resolveManualUpdateOutcome(
            info = com.velvet.app.data.UpdateInfo(
                appUpdateState = com.velvet.app.data.AppUpdateState.UpToDate("1.1.5", 9024),
                latestVersion = "1.1.5",
                latestVersionCode = 9024,
                bundledVersion = "1.1.5",
                bundledVersionCode = 9024,
            ),
            formattedVersion = "v1.1.5",
        )
        assertTrue(outcome is ManualUpdateOutcome.ShowToast)

        val report = buildDiagnosticsReportText(
            lastError = null,
            results = emptyList(),
            verdict = null,
            logs = emptyList(),
        )
        assertTrue(report.contains("VELVET SUPPORT REPORT"))
        assertFalse(report.contains("Git commit"))
        assertFalse(report.contains("Compose"))
    }
}
