# VELVET

[![Version](https://img.shields.io/badge/version-v2.0.0--beta.1-orange.svg)](https://github.com/Rkjbad50/velvet/releases/tag/v2.0.0-beta.1)
[![Platform](https://img.shields.io/badge/platform-Android%2012%2B%20(API%2031%2B)-green.svg)](https://developer.android.com)
[![License](https://img.shields.io/badge/license-GPLv3-blue.svg)](LICENSE)

An ad-free, open-source Android music streaming and offline playback client built with Jetpack Compose and Media3.

---

## What's New in v2.0.0-beta.1 (Beta — Build 338)

> **Beta Release**: Public beta of VELVET's rebuilt **YouTube Music Car + JioSaavn `320K AAC` Engine** architecture, **Zero-Seek Dual-Deck Crossfade**, **Browse Moods & Genres rebuild**, and **Spotify-inspired Now Playing**.

### Car + Engine Architecture
- **100% YouTube Music "Car"**: Home feed, Search, Browse, Queue, and Endless `/next` Radio/Autoplay are driven purely by YouTube Music for authentic discovery and consistent track recommendations.
- **JioSaavn `320K AAC` Primary "Engine"**: Fast direct-CDN `320K AAC` playback with `0%` YouTube `403` errors and instant start. Automatically falls back to YTM (`VISIONOS` → `ANDROID_VR` → `NEWPIPE`) only for YouTube-exclusive/rare tracks.
- **Verified Stability**: Fixed `OkHttpClient` thread/connection pool leaks, guarded IO collectors, added API-31 safe bounded reads (`ReleaseCheck.kt`), deduplicated `RegionTrendingRail` & all Browse lazy keys, and stripped `• plays` suffixes from JioSaavn artist matching.

### Zero-Seek Dual-Deck Overlapping Crossfade
- **True Overlapping Blend**: Rebuilt Crossfade with a pre-warmed secondary `ExoPlayer` deck (`handleAudioFocus = false`) that starts `4.5s` early and blends simultaneously with the outgoing track across `Smooth` (equal-power), `Linear`, and `Bass Swap` curves.
- **Zero-Seek Deck Swap**: At the end of the blend, `exo` and `MediaSession.player` swap seamlessly to the live incoming deck with zero `seekTo()`, eliminating restarts at `0:00`, micro-pauses, and repeated words.
- **Shared Audio Session**: Both decks share the primary `audioSessionId`, keeping **ULT Bass, EQ, Virtualizer, LoudnessEnhancer, and UHQ Upscaler** locked on both tracks throughout the transition.

### Browse — Moods & Moments + Genres Rebuilt
- **Full-Shelf Queue on Song / MV Tap**: Tapping any song or music video inside a Mood or Genre tile queues the entire shelf (or full page fallback with auto `radio = true` for single tracks) — no more empty queues on Next.
- **Complete Innertube Parsing**: `YtmRsBrowse.parseMoodPage()` now parses `musicShelfRenderer` and `musicResponsiveListItemRenderer` items alongside `musicCarouselShelfRenderer` and `gridRenderer`.
- **Unified Dynamic UI**: Shared `CategoryTopBar` and `CategoryHeroCard` across **Browse genres**, **Moods & moments**, and **Genres** — consistent shape/size (`minHeight = 196.dp`) with Play/Shuffle shown only when direct playable tracks exist.
- **Clean Recently Played**: Stopped saving broken synthetic `mood:` / `genre:` hub entries (`Album • 0 songs`) and auto-filtered legacy ones on load so only real songs and playlists appear with real artwork.

### Now Playing Polish
- **Proportional Alignment**: Dynamic Spotify-inspired layout with crisp `8dp` artwork corners matched exactly to the seekbar/title horizontal edges (`14dp` inset each side) and zero hardcoded layout gaps.
- **Poetic Flowing Live Lyrics**: Display-only, left-aligned synced lyric line in **italic serif** with a continuous feathered horizontal-gradient karaoke sweep (`Animatable` + `LinearEasing`), seated inside a fixed dynamic slot so cover art never shifts.
- **M3 Wider Seekbar & Crisp Transport Dock**: Wider height-proportional `WIDE` seekbar capsule, larger dynamic Play/Pause circle, and sharp Spotify-style SkipPrevious / SkipNext / Shuffle / Repeat / RepeatOne icons.

---

## What's New in v1.5.5

- **5× Faster Stream Resolution & 3-Client Failover**: Promoted `VisionOS` (`~400–500 ms`, clean `HTTP GET`) ahead of `InnerTube ANDROID_VR` and `NewPipeExtractor`, fixed the `fullOnly` lockout regression so non-fast failures never disable `VisionOS`, and removed `togglePreferredClient()` ping-ponging so all 3 clients rotate cleanly on CDN errors.
- **±5 Track Disk Pre-Warming**: Pre-downloads the opening `512 KB` of the next 5 and previous 5 tracks into `SimpleCache` (interleaved by proximity) for instant Next/Previous switching, with `CancellationException`-safe cancellation so rapid skipping never stalls playback.
- **`ytm-rs` / `vivi-music` Endless Queue**: Replaced the overly aggressive penalty-filtering loop with direct `/next` radio continuation (`upNext` consistently 10–15+ tracks ahead, zero frame drops).
- **Crossfade (`BETA`)**: Added a calm, minimal **Crossfade (`BETA`)** control under **Settings → Playback & Audio** (`Off` by default, `0–12s`, `Smooth` · `Linear` · `Bass Swap` curves) powered by a dedicated outgoing-tail player so the primary `MediaSession` player is never swapped or restarted.
- **Spotify-Strict Smart Shuffle**: Scoped cleanly to user-created playlists (`OFF → STANDARD → SMART → OFF`) with zero toast spam, distinct sparkle icon, and automatic `StreamResolver.related()` fallback.
- **Polish**: 20 curated themes (14 → 20), 18 procedural Canvas playlist cover graphics, fixed song-artwork playlist covers, unified theme-matched capsule meters (removed legacy yellow dashed bars), hardened `AudioFx` / `UHQ Upscaler` / 10-band EQ faders, and `Reduce animations` mode.

## What's New in v1.5.3

- **Mature Reduce Animations Mode (Low-Power & Accessibility)**: Added a system-wide **`Reduce animations`** toggle under **Settings → Appearance & Theme**. When enabled, VELVET eliminates heavy GPU morphs, rounded-corner clips, parallax depth scaling, shimmer shaders, vinyl spin, breathing ambient gradients, equalizer loops, wavy seekbar motion, tactile bounce springs, and tab/route slide transitions for instant, cool, battery-friendly performance on low-powered phones and tablets.
- **14 Curated Predefined Themes**: Replaced the old Light/Dark toggle & accent wheel with a dedicated, responsive **`Theme`** picker screen featuring 14 curated dark, light, AMOLED, and Material dynamic themes (2 columns on phones, 3 on small tablets, 4 on large tablets/landscape) with consistent open/close transitions.
- **Theme-Connected Now Playing Redesign**: Rebuilt Now Playing with a smooth 3-stop artwork gradient harmonized to the active theme, an opaque base layer that eliminates background flash/jitter during track skips, responsive `92%` width cover art, frosted Like button, refined `WavySeekBar`, and theme-matched controls.
- **Cleanup**: Removed unused `AccentColorScreen` and redundant theme helpers (~660+ lines of dead code).

## What's New in v1.5.2

- **Hardened Playback & Multi-Client Self-Healing**: Simplified back to a single clean `ExoPlayer` instance (removed dual-deck crossfade while stabilizing playback). Added 5-minute per-video failed-client blacklisting (`NewPipeExtractor` → `VisionOS` → `InnerTube ANDROID_VR` with `n`-parameter deobfuscation), synchronous IO cache eviction before retry, proper `GET` vs `POST` handling per client, and silent recovery without noisy `"Playback error: Source error"` toast spam.
- **ytm-rs Autoplay & End-of-Queue Continuation**: Primary radio path uses `YtmRsBrowse.radio` (`RDAMVM{id}`, `AUTOMIX_SETTING_NORMAL`, audio-only preference) with automatic end-of-queue continuation (`onQueueExhaustedAutoplay`).
- **Home & Discovery Polish**: Dynamic `"Featured for you"` & `"More from YT Music"` shelves tuned to your language/region, with calmer 60-minute refresh TTLs on non-live shelves so Home stays smooth while `Speed Dial` and `Because you listened to...` remain dynamic.
- **Responsive Now Playing & UHQ Upscaler**: ~95% width responsive cover art layout for phones & tablets, plus a 1-toggle **UHQ Upscaler** audio processor in Sound & EQ.
- **Stability, Security & Performance**: Bounded in-memory caches with `onTrimMemory` cleanup, R8 release obfuscation, fail-closed SHA-256 updater verification, lossless 10-band EQ persistence, and improved accessibility across key screens.

---

## Tech Stack

- **Language:** Kotlin `2.5.0`
- **UI:** Jetpack Compose (`BOM 2026.12.00`), Material 3
- **Media:** AndroidX Media3 (`1.12.0-rc02`) — ExoPlayer & MediaSession
- **Networking & Extraction:** NewPipeExtractor (`v0.27.2`), OkHttp (`5.5.1`), Coil (`3.7.0`), nanojson
- **SDK:** `minSdk 31` / `compileSdk 37.1` / `targetSdk 36`

---

## Installation

Download the latest signed APK from [**GitHub Releases**](https://github.com/Rkjbad50/velvet/releases/latest) on an Android 12+ device.

---

## Building from Source

```bash
gradle :app:assembleDebug       # Debug build
gradle :app:testDebugUnitTest   # Unit tests
gradle :app:assembleRelease     # Signed release (bring your own keystore)
```

Signing keys and keystores are **never** stored in this repository.

---

## License

Licensed under the [GNU General Public License v3.0](LICENSE).
