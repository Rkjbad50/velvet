# Changelog

All notable changes to **VELVET** are documented in this file.

---

## [v1.3] - 2026-12-12

### Added
- **Popularity-Aware Search Ranking (`SearchRanker`)**
  - Added honorific/prefix normalization (`shree`, `shri`, `sri`, `om`, `jai`, `the`, `a`) for query-relevance scoring so iconic originals are not penalized against shorter variants.
  - Added logarithmic play/view-count authority boost and official artist/Topic audio boost, alongside filtering generic/fake channels from the Artists carousel.
- **Same-Composition Blocker (`TrackDeduplicator` & `QueueAutoplayManager`)**
  - Added `extractCompositionKey(track)` to collapse variant covers/remixes/reuploads of the same song across Autoplay and Smart Queue while keeping distinct related tracks.
- **Dynamic Radio & Queue Variety**
  - Integrated YouTube Music dynamic radio (`RDAMVM<videoId>`) candidate fetching, a persistent rolling 60-track `recentSurfacedKeys` freshness penalty, and weighted probabilistic sampling for varied queues across sessions.

### Changed
- **Spotify-Style Queue Sheet & Gestures**
  - Rebuilt Queue Sheet vertical gesture arbitration with strict 3-stop detents (`Closed`, `Half`, `Full`) and velocity-independent single-step transitions so normal drags move cleanly one stop per gesture.
  - Refined horizontal queue row swipes with subtle `6.dp` corner roundness and floating drag-handle (`≡`) track reordering.
- **Settings Organization**
  - Moved **Listening languages** and **Chart region** from *Appearance & Theme* to *Playback*.
  - Audited all Settings toggles and removed irrelevant Developer Options entries and the obsolete queue drag-handle toggle.

### Fixed
- **Search Scroll & Pagination Crash**
  - Fixed fatal crash when scrolling paginated *More from YouTube* results by enforcing unique composite item keys, page-scoped deduplication without mid-scroll re-sorting, an in-flight `isLoadingMoreSearch` lock, null/mixed-type guards, and immutable UI state snapshots.
- **SystemUI / OS Freeze & Touch Latency**
  - Fixed app-induced SystemUI freezes and touch drops by reducing main-thread churn, stabilizing image/network concurrency, and accelerating Artist Radio / Autoplay track loading.
- **Light Mode & Keyboard UX**
  - Fixed Library/Search keyboard IME layout jumps and improved Light Mode switch/contrast visibility.

---

## [v1.2]

### Added
- **Unified Search Engine (`reco2.search`)** with progressive tier-aware results across Songs, Artists, Albums, Playlists, and YouTube.
- **Recommendation & Identity Engine (`reco2`)** with transliteration-safe song identity, source trust tiers, taste memory, skip tracking, and session-context scoring.
- **Home Regional Trending Chart** with language-scoped chart rotation and settings picker.
- **Redesigned Artist Page** with individual artist credits and organized sections.

### Changed
- **Settings Redesign** with compact category index and nested subcategories.
- **Now Playing** cover art swipe gesture and transition polish.

---

## [v1.1]

- Core player stabilization, queue checkpoint reconciliation, progressive cover art caching (`CoverArtCache`), and centralized IME focus handling.

---

## [v1.0-beta]

- Initial public beta release of VELVET with Media3 playback, Equalizer & ULT Bass, lyrics lookup, offline downloads, and Material 3 Compose UI.
