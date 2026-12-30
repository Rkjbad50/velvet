// Adapted in part from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile)
// Copyright (c) grapedjuice — Licensed under GPL-3.0.
package com.velvet.app.ui.home

import androidx.compose.runtime.Immutable

/** What a dynamic part of Home is drawn as. */
internal enum class PartKind {
    /** VELVET preserved: Top 4 dynamically fitted playlists at the top. */
    TopPlaylists,

    /** VELVET preserved: CD animation Now Playing card. */
    CdNowPlaying,

    /** VELVET preserved: 2-page Speed Dial (dynamically refreshed from listening history). */
    Dial,

    /** Banner carousel of Quick Play recommendations. */
    QuickPlay,

    /** Interval-rotating recommendations based on listening history ("Because you listened to ..."). */
    Because,

    /** Dedicated Community playlists shelf. */
    Community,

    /** Aeri-style wide "Mixed for you" shelf. */
    Mixes,

    /** Circular row of followed/recent artists. */
    Followed,

    /** Locally derived from listening history: played ≥3 times before 30 days ago, rarely since. */
    Forgotten,

    /** Unplayed songs and recent releases from the listener's top artists. */
    Artists,

    /** Top 3 ranked preview on Home + full Top 20 TitledPage overlay. */
    TopSongs,

    /** Generic dynamic YTM shelf (Covers, Videos, New releases, From the community, etc.). */
    Shelf,
}

/** Persistent user customization for Home (no hardcoded shelf titles). */
@Immutable
data class HomeSetup(
    /** Hidden section identifiers paired with their last seen display title. */
    val hidden: List<Pair<String, String>> = emptyList(),
    /** Section keys ordered by the user; empty until rearranged. */
    val order: List<String> = emptyList(),
) {
    fun hides(name: String): Boolean = hidden.any { it.first == name }
}

/**
 * One reorderable, hideable part of Home.
 * Identified by [name] (stable constant for app-owned sections, or the server title for YTM shelves).
 * [key] is disambiguated when multiple shelves share the same title.
 */
@Immutable
internal data class HomePart(
    val kind: PartKind,
    val name: String,
    val title: String,
    val key: String = name,
    val artUrl: String = "",
)

/**
 * Pure, testable ordering, deduplication, and skeleton-prediction logic for HomeScreen.
 */
internal object HomeParts {
    const val TOP_PLAYLISTS = "top_playlists"
    const val CD_NOW_PLAYING = "cd_now_playing"
    const val DIAL = "speed_dial"
    const val QUICK_PLAY = "quick_play"
    const val BECAUSE = "because_you_listened"
    const val COMMUNITY = "community_playlists"
    const val MIXES = "mixes"
    const val FOLLOWED = "artists_you_follow"
    const val FORGOTTEN = "forgotten_favorites"
    const val ARTISTS = "from_your_artists"
    const val TOP_SONGS = "top_songs"

    /** Minimum items required before showing an app-derived section. */
    const val FEWEST_OWN = 4

    /** Number of generic shelves shown before late-arriving app sections (`Artists`, `TopSongs`). */
    const val BEFORE_LATE = 2

    /** Maximum remembered section positions. */
    private const val KEPT = 150

    /** Minimum / maximum skeleton blocks predicted while Home is loading. */
    private const val LEAST_EXPECTED = 2
    private const val MOST_EXPECTED = 5

    private val OWN_KINDS: LinkedHashMap<String, PartKind> = linkedMapOf(
        FOLLOWED to PartKind.Followed,
        FORGOTTEN to PartKind.Forgotten,
        ARTISTS to PartKind.Artists,
        TOP_SONGS to PartKind.TopSongs,
    )

    /**
     * Generates unique keys for [items], appending `\n2`, `\n3`, ... only when a duplicate occurs.
     */
    fun <T> distinctKeys(items: List<T>, baseKey: (T) -> String): List<String> {
        val seen = HashMap<String, Int>()
        return items.map { item ->
            val base = baseKey(item)
            val count = (seen[base] ?: 0) + 1
            seen[base] = count
            if (count == 1) base else "$base\n$count"
        }
    }

    /**
     * Builds the default ordered list of available [HomePart]s from dynamic availability flags.
     */
    fun build(
        hasTopPlaylists: Boolean,
        topPlaylistsArt: String = "",
        showCdCard: Boolean,
        cdArt: String = "",
        hasDial: Boolean,
        dialArt: String = "",
        hasQuickPlay: Boolean = false,
        quickPlayArt: String = "",
        becauseTitle: String? = null,
        becauseArt: String = "",
        communityCount: Int = 0,
        communityArt: String = "",
        mixesTitle: String? = null,
        mixesArt: String = "",
        followedCount: Int = 0,
        followedArt: String = "",
        forgottenCount: Int = 0,
        forgottenArt: String = "",
        artistsCount: Int = 0,
        artistsArt: String = "",
        topSongsCount: Int = 0,
        topSongsTitle: String = "Trending 20",
        topSongsArt: String = "",
        shelfEntries: List<Pair<String, String>> = emptyList(),
        isMoodFeed: Boolean = false,
    ): List<HomePart> {
        val out = ArrayList<HomePart>()
        if (!isMoodFeed && hasTopPlaylists) {
            out += HomePart(PartKind.TopPlaylists, TOP_PLAYLISTS, "Your playlists", artUrl = topPlaylistsArt)
        }
        if (!isMoodFeed && showCdCard) {
            out += HomePart(PartKind.CdNowPlaying, CD_NOW_PLAYING, "Now playing", artUrl = cdArt)
        }
        if (hasQuickPlay) {
            out += HomePart(PartKind.QuickPlay, QUICK_PLAY, "Quick play", artUrl = quickPlayArt)
        }
        if (hasDial) {
            out += HomePart(PartKind.Dial, DIAL, "Speed dial", artUrl = dialArt)
        }
        if (!isMoodFeed && !becauseTitle.isNullOrBlank()) {
            out += HomePart(PartKind.Because, BECAUSE, becauseTitle, artUrl = becauseArt)
        }
        if (!mixesTitle.isNullOrBlank()) {
            out += HomePart(PartKind.Mixes, mixesTitle, mixesTitle, artUrl = mixesArt)
        }
        if (!isMoodFeed && communityCount > 0) {
            out += HomePart(PartKind.Community, COMMUNITY, "Community playlists", artUrl = communityArt)
        }
        if (!isMoodFeed && followedCount > 0) {
            out += HomePart(PartKind.Followed, FOLLOWED, "Artists you follow", artUrl = followedArt)
        }
        if (!isMoodFeed && forgottenCount >= FEWEST_OWN) {
            out += HomePart(PartKind.Forgotten, FORGOTTEN, "Forgotten favorites", artUrl = forgottenArt)
        }
        val shelves = shelfEntries.map { (title, art) ->
            HomePart(PartKind.Shelf, title, title, artUrl = art)
        }
        out += shelves.take(BEFORE_LATE)
        if (!isMoodFeed && artistsCount >= FEWEST_OWN) {
            out += HomePart(PartKind.Artists, ARTISTS, "From your artists", artUrl = artistsArt)
        }
        if (!isMoodFeed && topSongsCount >= 3) {
            out += HomePart(PartKind.TopSongs, TOP_SONGS, topSongsTitle, artUrl = topSongsArt)
        }
        out += shelves.drop(BEFORE_LATE)

        // Reserve stable app-owned keys first so no server shelf title can collide with them.
        val reserved = listOf(TOP_PLAYLISTS, CD_NOW_PLAYING, QUICK_PLAY, DIAL, BECAUSE, COMMUNITY, FOLLOWED, FORGOTTEN, ARTISTS, TOP_SONGS)
        val keys = distinctKeys(reserved + out.map { it.name }) { it }.drop(reserved.size)
        return out.mapIndexed { index, part ->
            val stable = when (part.kind) {
                PartKind.TopPlaylists -> TOP_PLAYLISTS
                PartKind.CdNowPlaying -> CD_NOW_PLAYING
                PartKind.QuickPlay -> QUICK_PLAY
                PartKind.Dial -> DIAL
                PartKind.Because -> BECAUSE
                PartKind.Community -> COMMUNITY
                PartKind.Followed -> FOLLOWED
                PartKind.Forgotten -> FORGOTTEN
                PartKind.Artists -> ARTISTS
                PartKind.TopSongs -> TOP_SONGS
                PartKind.Mixes, PartKind.Shelf -> keys[index]
            }
            part.copy(key = stable)
        }
    }

    /** Returns [parts] in the user's saved [order], including hidden ones. */
    fun arranged(parts: List<HomePart>, order: List<String>): List<HomePart> {
        val byKey = parts.associateBy { it.key }
        return arrange(parts.map { it.key }, order).map(byKey::getValue)
    }

    /** Returns visible [parts] in the user's saved order. */
    fun shown(parts: List<HomePart>, setup: HomeSetup): List<HomePart> =
        arranged(parts, setup.order).filterNot { setup.hides(it.name) }

    /**
     * Places any keys present in [order] into their relative slots while leaving new/unseen keys
     * in their natural positions.
     */
    fun arrange(keys: List<String>, order: List<String>): List<String> {
        val here = keys.toHashSet()
        val placed = order.filter { it in here }.distinct()
        val slots = placed.toHashSet()
        val next = placed.iterator()
        return keys.map { if (it in slots) next.next() else it }
    }

    /**
     * Moves [key] to index [to] inside [shown], preserving relative positions of hidden keys
     * and of previously ordered keys not currently present in this feed.
     */
    fun move(
        keys: List<String>,
        shown: List<String>,
        order: List<String>,
        key: String,
        to: Int,
    ): List<String> {
        val at = shown.indexOf(key)
        val other = shown.getOrNull(to)
        if (at < 0 || other == null || to == at) return order
        val now = keys.toMutableList()
        now.remove(key)
        val beside = now.indexOf(other)
        now.add(if (to < at) beside else beside + 1, key)
        order.forEachIndexed { i, k ->
            if (k !in now) {
                val before = order.subList(0, i).lastOrNull { it in now }
                now.add(if (before == null) 0 else now.indexOf(before) + 1, k)
            }
        }
        return now.take(KEPT)
    }

    /**
     * Predicts skeleton sections while the feed is loading, matching the user's saved order.
     */
    fun expected(
        setup: HomeSetup,
        showCdCard: Boolean,
        isMoodFeed: Boolean = false,
        hasOwnHistory: Boolean = false,
        hasFollowed: Boolean = false,
        hasTopSongs: Boolean = false,
    ): List<PartKind> {
        val kinds = LinkedHashMap<String, PartKind>()
        if (!isMoodFeed) {
            kinds[TOP_PLAYLISTS] = PartKind.TopPlaylists
            if (showCdCard) kinds[CD_NOW_PLAYING] = PartKind.CdNowPlaying
        }
        kinds[DIAL] = PartKind.Dial
        if (!isMoodFeed) {
            if (hasFollowed) kinds[FOLLOWED] = PartKind.Followed
            if (hasOwnHistory) {
                kinds[FORGOTTEN] = PartKind.Forgotten
                kinds[ARTISTS] = PartKind.Artists
            }
            if (hasTopSongs) kinds[TOP_SONGS] = PartKind.TopSongs
        }
        for (key in setup.order) {
            if (key !in kinds && key !in OWN_KINDS) {
                kinds[key] = PartKind.Shelf
            }
        }
        val ordered = arrange(kinds.keys.toList(), setup.order)
            .filterNot { key -> setup.hides(key.substringBefore('\n')) }
            .map(kinds::getValue)
            .take(MOST_EXPECTED)
        return ordered + List((LEAST_EXPECTED - ordered.size).coerceAtLeast(0)) { PartKind.Shelf }
    }
}
