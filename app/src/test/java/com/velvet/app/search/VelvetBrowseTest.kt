package com.velvet.app.search

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class VelvetBrowseTest {

    @Test
    fun extractArtistId_handlesUrlsAndRawIds() {
        assertEquals("UC_abc123", VelvetBrowse.extractArtistId("https://music.youtube.com/channel/UC_abc123"))
        assertEquals("UC_xyz", VelvetBrowse.extractArtistId("https://music.youtube.com/browse/UC_xyz?foo=1"))
        assertEquals("UC_raw", VelvetBrowse.extractArtistId("UC_raw"))
    }

    @Test
    fun parseMoods_extractsGroupsAndColors() {
        val raw = """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "gridRenderer": {
                              "header": { "gridHeaderRenderer": { "title": { "runs": [{ "text": "Moods & moments" }] } } },
                              "items": [{
                                "musicNavigationButtonRenderer": {
                                  "buttonText": { "runs": [{ "text": "Focus" }] },
                                  "solid": { "leftStripeColor": 4286141768 },
                                  "clickCommand": { "browseEndpoint": { "params": "PARAM_FOCUS" } }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()
        val groups = VelvetBrowse.parseMoods(JsonParser.`object`().from(raw))
        assertEquals(1, groups.size)
        assertEquals("Moods & moments", groups[0].title)
        assertEquals("Focus", groups[0].moods[0].title)
        assertEquals("PARAM_FOCUS", groups[0].moods[0].params)
    }

    @Test
    fun parseArtist_extractsHeroTopSongsAndReleases() {
        val raw = """
            {
              "header": {
                "musicImmersiveHeaderRenderer": {
                  "title": { "runs": [{ "text": "Pritam" }] },
                  "monthlyListenerCount": { "runs": [{ "text": "45M monthly audience" }] },
                  "description": { "runs": [{ "text": "Indian music composer." }] },
                  "thumbnail": {
                    "musicThumbnailRenderer": {
                      "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/pritam=w1200-h500", "width": 1200, "height": 500 }] }
                    }
                  },
                  "subscriptionButton": {
                    "subscribeButtonRenderer": {
                      "subscriberCountText": { "runs": [{ "text": "3.1M subscribers" }] }
                    }
                  }
                }
              },
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicShelfRenderer": {
                                "contents": [{
                                  "musicResponsiveListItemRenderer": {
                                    "playlistItemData": { "videoId": "BddP6PYo2gs" },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Kesariya" }] } } },
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Pritam • 500M plays • 4:28" }] } } }
                                    ],
                                    "thumbnail": {
                                      "musicThumbnailRenderer": {
                                        "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/k=w120-h120", "width": 120, "height": 120 }] }
                                      }
                                    }
                                  }
                                }]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{ "text": "Albums" }] } } },
                                "contents": [{
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [{ "text": "Brahmastra" }] },
                                    "subtitle": { "runs": [{ "text": "Album • 2022" }] },
                                    "navigationEndpoint": {
                                      "browseEndpoint": {
                                        "browseId": "MPREb_brahma",
                                        "browseEndpointContextSupportedConfigs": {
                                          "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                        }
                                      }
                                    },
                                    "thumbnailRenderer": {
                                      "musicThumbnailRenderer": {
                                        "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/b=w544-h544", "width": 544, "height": 544 }] }
                                      }
                                    }
                                  }
                                }]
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
        val artist = VelvetBrowse.parseArtist(JsonParser.`object`().from(raw), "UC_pritam")
        assertNotNull(artist)
        assertEquals("Pritam", artist!!.name)
        assertEquals("3.1M subscribers", artist.subscribers)
        assertEquals("45M monthly audience", artist.monthlyAudience)
        assertEquals(1, artist.topSongs.size)
        assertEquals("Kesariya", artist.topSongs[0].title)
        assertEquals(500_000_000L, artist.topSongs[0].viewCount)
        assertEquals(1, artist.releaseShelves.size)
        assertEquals("Albums", artist.releaseShelves[0].title)
        assertEquals("Brahmastra", artist.releaseShelves[0].cards[0].title)
    }

    @Test
    fun parsePanelPage_unwrapsVideoWrapperAndPrefersAudio() {
        val raw = """
            {
              "contents": [
                {
                  "playlistPanelVideoWrapperRenderer": {
                    "primaryRenderer": {
                      "playlistPanelVideoRenderer": {
                        "videoId": "BddP6PYo2gs",
                        "title": { "runs": [{ "text": "Kesariya" }] },
                        "longBylineText": { "runs": [{ "text": "Pritam • 500M plays" }] },
                        "lengthText": { "runs": [{ "text": "4:28" }] },
                        "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/k=w120-h120", "width": 120, "height": 120 }] },
                        "navigationEndpoint": {
                          "watchEndpoint": {
                            "videoId": "BddP6PYo2gs",
                            "watchEndpointMusicSupportedConfigs": {
                              "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_ATV" }
                            }
                          }
                        }
                      }
                    }
                  }
                },
                {
                  "playlistPanelVideoRenderer": {
                    "videoId": "dQw4w9WgXcQ",
                    "title": { "runs": [{ "text": "Some MV" }] },
                    "longBylineText": { "runs": [{ "text": "Channel" }] },
                    "lengthText": { "runs": [{ "text": "3:33" }] },
                    "thumbnail": { "thumbnails": [{ "url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", "width": 480, "height": 360 }] },
                    "navigationEndpoint": {
                      "watchEndpoint": {
                        "videoId": "dQw4w9WgXcQ",
                        "watchEndpointMusicSupportedConfigs": {
                          "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_OMV" }
                        }
                      }
                    }
                  }
                }
              ],
              "continuations": [{ "nextRadioContinuationData": { "continuation": "RAD_NEXT_1" } }]
            }
        """.trimIndent()
        val (items, token) = VelvetBrowse.parsePanelPage(JsonParser.`object`().from(raw))
        assertEquals(2, items.size)
        assertEquals("RAD_NEXT_1", token)
        val audioOnly = VelvetBrowse.radioAudioTracks(items)
        assertEquals(1, audioOnly.size)
        assertEquals("Kesariya", audioOnly[0].title)
    }

    @Test
    fun parseHome_extractsOfficialCarouselShelves() {
        val raw = """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicCarouselShelfRenderer": {
                              "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{ "text": "Mixed for you" }] } } },
                              "contents": [{
                                "musicTwoRowItemRenderer": {
                                  "title": { "runs": [{ "text": "My Supermix" }] },
                                  "subtitle": { "runs": [{ "text": "YouTube Music" }] },
                                  "navigationEndpoint": {
                                    "browseEndpoint": {
                                      "browseId": "VLRDCLAK5uy_mix",
                                      "browseEndpointContextSupportedConfigs": {
                                        "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PLAYLIST" }
                                      }
                                    }
                                  },
                                  "thumbnailRenderer": {
                                    "musicThumbnailRenderer": {
                                      "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/m=w544-h544", "width": 544, "height": 544 }] }
                                    }
                                  }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()
        val page = VelvetBrowse.parseHome(JsonParser.`object`().from(raw))
        assertEquals(1, page.shelves.size)
        assertEquals("Mixed for you", page.shelves[0].title)
        assertEquals("My Supermix", page.shelves[0].cards[0].title)
    }
}
