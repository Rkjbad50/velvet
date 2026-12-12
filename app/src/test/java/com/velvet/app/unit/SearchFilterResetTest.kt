package com.velvet.app.unit

import com.velvet.app.ui.SEARCH_RESULT_ARTIST_SUBTITLE_CLICKABLE
import com.velvet.app.ui.SearchFilter
import com.velvet.app.ui.nextSearchFilter
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchFilterResetTest {

    @Test
    fun newSearchResetsToAllButReSubmitAndFilterSwitchKeepSelection() {
        assertEquals(SearchFilter.All, nextSearchFilter(SearchFilter.Artists, reset = true))
        assertEquals(SearchFilter.All, nextSearchFilter(SearchFilter.Playlists, reset = true))
        assertEquals(SearchFilter.Artists, nextSearchFilter(SearchFilter.Artists, reset = false))
        assertEquals(SearchFilter.Songs, nextSearchFilter(SearchFilter.Songs, reset = false))
    }

    @Test
    fun searchResultArtistSubtitlesAreNotClickable() {
        assertEquals(false, SEARCH_RESULT_ARTIST_SUBTITLE_CLICKABLE)
    }
}
