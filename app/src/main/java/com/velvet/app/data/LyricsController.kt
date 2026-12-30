package com.velvet.app.data

import com.velvet.app.VelvetApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Shared lyrics state for the currently playing track (derived from Aeri Mobile's `LyricsModel`). */
sealed interface LyricsUiState {
    data object NotRequested : LyricsUiState
    data object Loading : LyricsUiState
    data object Missing : LyricsUiState
    data object Failed : LyricsUiState
    data class Found(val result: Lyrics.Result) : LyricsUiState
}

/**
 * App-wide lyrics controller so lyrics start loading IMMEDIATELY when a track begins playing,
 * instead of waiting for the user to open Now Playing or the Lyrics page.
 * Both the Now Playing live line and the full-screen Lyrics overlay observe the same [state].
 */
object LyricsController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<LyricsUiState>(LyricsUiState.Loading)
    val state: StateFlow<LyricsUiState> = _state.asStateFlow()

    @Volatile private var activeSongId: String? = null
    @Volatile private var activeJob: Job? = null

    /**
     * Ensures lyrics for [song] are loaded (or cached immediately on frame 0).
     * Calling this repeatedly for the same song is a safe no-op unless [force] is true.
     */
    fun ensureLoaded(song: Song, automatic: Boolean, force: Boolean = false) {
        if (!force && activeSongId == song.id) {
            val cur = _state.value
            if (cur is LyricsUiState.Found || cur is LyricsUiState.Missing || activeJob?.isActive == true) return
        }

        activeSongId = song.id
        activeJob?.cancel()

        // Instant hit from memory or disk cache
        Lyrics.peek(song.id)?.let { cached ->
            _state.value = LyricsUiState.Found(cached)
            return
        }

        if (!automatic && !force) {
            _state.value = LyricsUiState.NotRequested
            return
        }

        _state.value = LyricsUiState.Loading
        activeJob = scope.launch {
            var emittedPartial = false
            for (attempt in 0..1) {
                try {
                    val result = Lyrics.find(
                        client = VelvetApp.http,
                        song = song,
                        onPart = { partial ->
                            if (activeSongId == song.id) {
                                emittedPartial = true
                                _state.value = LyricsUiState.Found(partial)
                            }
                        },
                    )
                    if (activeSongId != song.id) return@launch
                    _state.value = if (result != null) {
                        LyricsUiState.Found(result)
                    } else if (emittedPartial) {
                        _state.value
                    } else {
                        LyricsUiState.Missing
                    }
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (attempt == 0) {
                        delay(600L)
                    } else if (activeSongId == song.id && !emittedPartial) {
                        _state.value = LyricsUiState.Failed
                    }
                }
            }
        }
    }

    fun refresh(song: Song) {
        ensureLoaded(song, automatic = true, force = true)
    }
}
