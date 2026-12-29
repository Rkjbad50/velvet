package com.velvet.app.search

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VelvetSearchTest {

    @Test
    fun parseLead_extractsTopArtistSpellingAndShelves() {
        val raw = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "selected": true,
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicCardShelfRenderer": {
                                "title": {
                                  "runs": [{
                                    "text": "Arijit Singh",
                                    "navigationEndpoint": {
                                      "browseEndpoint": {
                                        "browseId": "UC123456",
                                        "browseEndpointContextSupportedConfigs": {
                                          "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                        }
                                      }
                                    }
                                  }]
                                },
                                "subtitle": { "runs": [{ "text": "Artist • 50M monthly audience" }] },
                                "thumbnail": {
                                  "musicThumbnailRenderer": {
                                    "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/art=w120-h120", "width": 120, "height": 120 }] }
                                  }
                                }
                              }
                            },
                            {
                              "itemSectionRenderer": {
                                "contents": [
                                  {
                                    "didYouMeanRenderer": {
                                      "correctedQuery": { "runs": [{ "text": "arijit singh" }] }
                                    }
                                  },
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "MPREb_album1",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                          }
                                        }
                                      },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Aashiqui 2" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Album • Mithoon • 2013" }] } } }
                                      ],
                                      "thumbnail": {
                                        "musicThumbnailRenderer": {
                                          "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/alb=w60-h60", "width": 60, "height": 60 }] }
                                        }
                                      }
                                    }
                                  }
                                ]
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()
        val lead = VelvetSearch.parseLead(JsonParser.`object`().from(raw))
        assertNotNull(lead.top)
        assertEquals("Arijit Singh", lead.top!!.title)
        assertTrue(lead.top!!.round)
        assertTrue(lead.top!!.target is BrowseTarget.ArtistTarget)
        assertEquals(SearchSpelling.DidYouMean("arijit singh"), lead.spelling)
        assertEquals(1, lead.albums.size)
        assertEquals("Aashiqui 2", lead.albums[0].title)
    }

    @Test
    fun parseTrackPage_readsContinuationAndSongs() {
        val raw = """
            {
              "continuationContents": {
                "musicShelfContinuation": {
                  "contents": [
                    {
                      "musicResponsiveListItemRenderer": {
                        "playlistItemData": { "videoId": "dQw4w9WgXcQ" },
                        "flexColumns": [
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Never Gonna Give You Up" }] } } },
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [
                            { "text": "Rick Astley", "navigationEndpoint": { "browseEndpoint": { "browseId": "UCrick" } } },
                            { "text": " • " },
                            { "text": "13M plays" },
                            { "text": " • " },
                            { "text": "3:33" }
                          ] } } }
                        ],
                        "thumbnail": {
                          "musicThumbnailRenderer": {
                            "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/t=w120-h120", "width": 120, "height": 120 }] }
                          }
                        }
                      }
                    }
                  ],
                  "continuations": [{ "nextContinuationData": { "continuation": "TOKEN_NEXT_2" } }]
                }
              }
            }
        """.trimIndent()
        val page = VelvetSearch.parseTrackPage(JsonParser.`object`().from(raw))
        assertEquals(1, page.tracks.size)
        assertEquals("dQw4w9WgXcQ", page.tracks[0].id)
        assertEquals("Rick Astley", page.tracks[0].artist)
        assertEquals(213L, page.tracks[0].durationSec)
        assertEquals(13_000_000L, page.tracks[0].viewCount)
        assertEquals("TOKEN_NEXT_2", page.continuation)
    }

    @Test
    fun parseSuggestionsResponse_extractsTermsAndHits() {
        val raw = """
            {
              "contents": [
                {
                  "searchSuggestionsSectionRenderer": {
                    "contents": [
                      { "searchSuggestionRenderer": { "suggestion": { "runs": [{ "text": "kesariya" }] } } },
                      {
                        "musicResponsiveListItemRenderer": {
                          "playlistItemData": { "videoId": "BddP6PYo2gs" },
                          "flexColumns": [
                            { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Kesariya" }] } } },
                            { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Song • Pritam • Arijit Singh" }] } } }
                          ],
                          "thumbnail": {
                            "musicThumbnailRenderer": {
                              "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/k=w60-h60", "width": 60, "height": 60 }] }
                            }
                          }
                        }
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val sug = VelvetSearch.parseSuggestionsResponse(JsonParser.`object`().from(raw))
        assertEquals(listOf("kesariya"), sug.terms)
        assertEquals(1, sug.hits.size)
        assertEquals("Kesariya", sug.hits[0].title)
    }
}
