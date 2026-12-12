package com.velvet.app.unit

import com.grack.nanojson.JsonParser
import com.velvet.app.data.YouTubeMusicInnertube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedSearchInnertubeParserTest {

    private val searchJson = """
{
  "contents": {
    "tabbedSearchResultsRenderer": {
      "tabs": [
        {
          "tabRenderer": {
            "title": "Search",
            "content": {
              "sectionListRenderer": {
                "contents": [
                  {
                    "musicShelfRenderer": {
                      "title": {"runs": [{"text": "Songs"}]},
                      "contents": [
                        {
                          "musicResponsiveListItemRenderer": {
                            "playlistItemData": {"videoId": "vid00000001"},
                            "overlay": {
                              "musicItemThumbnailOverlayRenderer": {
                                "content": {
                                  "musicPlayButtonRenderer": {
                                    "playNavigationEndpoint": {
                                      "watchEndpoint": {
                                        "videoId": "vid00000001",
                                        "watchEndpointMusicSupportedConfigs": {
                                          "watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_OMV"}
                                        }
                                      }
                                    }
                                  }
                                }
                              }
                            },
                            "flexColumns": [
                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Kesariya (DJ Remix)"}]}}},
                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Arijit Singh"}, {"text": "•"}, {"text": "0:32"}]}}}
                            ],
                            "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/vid00000001/hqdefault.jpg", "width": 480, "height": 360}]}}}
                          }
                        },
                        {
                          "continuationItemRenderer": {
                            "continuationEndpoint": {"continuationCommand": {"token": "SEARCH_CONT_1"}}
                          }
                        }
                      ]
                    }
                  },
                  {
                    "musicShelfRenderer": {
                      "title": {"runs": [{"text": "Albums"}]},
                      "contents": [
                        {
                          "musicTwoRowItemRenderer": {
                            "title": {"runs": [{"text": "Kesariya Album"}]},
                            "subtitle": {"runs": [{"text": "Arijit Singh • Album"}]},
                            "navigationEndpoint": {
                              "browseEndpoint": {
                                "browseId": "MPREalbum1",
                                "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ALBUM"}}
                              }
                            },
                            "thumbnailRenderer": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/album1", "width": 544, "height": 544}]}}}
                          }
                        },
                        {
                          "musicTwoRowItemRenderer": {
                            "title": {"runs": [{"text": "Arijit Singh Hits"}]},
                            "subtitle": {"runs": [{"text": "Playlist • 50 songs"}]},
                            "navigationEndpoint": {
                              "browseEndpoint": {
                                "browseId": "VLplaylist1",
                                "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_PLAYLIST"}}
                              }
                            },
                            "thumbnailRenderer": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/playlist1", "width": 544, "height": 544}]}}}
                          }
                        },
                        {
                          "musicTwoRowItemRenderer": {
                            "title": {"runs": [{"text": "Arijit Singh"}]},
                            "subtitle": {"runs": [{"text": "Artist"}]},
                            "navigationEndpoint": {
                              "browseEndpoint": {
                                "browseId": "UCartist1",
                                "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ARTIST"}}
                              }
                            },
                            "thumbnailRenderer": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://yt3.googleusercontent.com/artist1", "width": 544, "height": 544}]}}}
                          }
                        }
                      ]
                    }
                  }
                ]
              }
            }
          }
        }
      ]
    }
  }
}
""".trimIndent()

    private val localizedSubtitleJson = """
{
  "contents": {
    "tabbedSearchResultsRenderer": {
      "tabs": [
        {
          "tabRenderer": {
            "content": {
              "sectionListRenderer": {
                "contents": [
                  {
                    "musicShelfRenderer": {
                      "contents": [
                        {
                          "musicResponsiveListItemRenderer": {
                            "playlistItemData": {"videoId": "vid00000001"},
                            "overlay": {
                              "musicItemThumbnailOverlayRenderer": {
                                "content": {
                                  "musicPlayButtonRenderer": {
                                    "playNavigationEndpoint": {
                                      "watchEndpoint": {
                                        "videoId": "vid00000001",
                                        "watchEndpointMusicSupportedConfigs": {
                                          "watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_ATV"}
                                        }
                                      }
                                    }
                                  }
                                }
                              }
                            },
                            "flexColumns": [
                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Kesariya"}]}}},
                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                                {"text": "गाना"},
                                {"text": "Arijit Singh", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCartist1"}}},
                                {"text": "•"},
                                {"text": "Kesariya (Album)"},
                                {"text": "•"},
                                {"text": "3:24"}
                              ]}}}
                            ],
                            "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/k1", "width": 544, "height": 544}]}}}
                          }
                        },
                        {
                          "musicResponsiveListItemRenderer": {
                            "playlistItemData": {"videoId": "vid00000002"},
                            "overlay": {
                              "musicItemThumbnailOverlayRenderer": {
                                "content": {
                                  "musicPlayButtonRenderer": {
                                    "playNavigationEndpoint": {
                                      "watchEndpoint": {
                                        "videoId": "vid00000002",
                                        "watchEndpointMusicSupportedConfigs": {
                                          "watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_ATV"}
                                        }
                                      }
                                    }
                                  }
                                }
                              }
                            },
                            "flexColumns": [
                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Pehla Nasha"}]}}},
                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                                {"text": "गाना"},
                                {"text": "Kumar Sanu"},
                                {"text": "•"},
                                {"text": "0:30"}
                              ]}}}
                            ],
                            "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/k2", "width": 544, "height": 544}]}}}
                          }
                        }
                      ]
                    }
                  }
                ]
              }
            }
          }
        }
      ]
    }
  }
}
""".trimIndent()

    private val multiArtistSubtitleJson = """
{
  "contents": {
    "tabbedSearchResultsRenderer": {
      "tabs": [
        {
          "tabRenderer": {
            "content": {
              "sectionListRenderer": {
                "contents": [
                  {
                    "musicShelfRenderer": {
                      "contents": [
                        {
                          "musicResponsiveListItemRenderer": {
                            "playlistItemData": {"videoId": "vid00000003"},
                            "overlay": {
                              "musicItemThumbnailOverlayRenderer": {
                                "content": {
                                  "musicPlayButtonRenderer": {
                                    "playNavigationEndpoint": {
                                      "watchEndpoint": {
                                        "videoId": "vid00000003",
                                        "watchEndpointMusicSupportedConfigs": {
                                          "watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_ATV"}
                                        }
                                      }
                                    }
                                  }
                                }
                              }
                            },
                            "flexColumns": [
                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Collab Track"}]}}},
                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                                {"text": "गाना"},
                                {"text": "Artist One", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCartist1"}}},
                                {"text": ","},
                                {"text": "Artist Two", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCartist2"}}},
                                {"text": "&"},
                                {"text": "Artist Three", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCartist3"}}},
                                {"text": "•"},
                                {"text": "4:00"}
                              ]}}}
                            ],
                            "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/k3", "width": 544, "height": 544}]}}}
                          }
                        }
                      ]
                    }
                  }
                ]
              }
            }
          }
        }
      ]
    }
  }
}
""".trimIndent()

    @Test
    fun strictParserStillRejectsVideoAndShortRemixWhileLooseParserKeepsThem() {
        val root = JsonParser.`object`().from(searchJson)
        assertTrue(YouTubeMusicInnertube.parseSearchOrBrowseSongsJson(root).isEmpty())

        val loose = YouTubeMusicInnertube.parseSearchOrBrowseSongsJson(root, relaxed = true)
        assertEquals(1, loose.size)
        assertEquals("vid00000001", loose.first().id)
        assertEquals("Kesariya (DJ Remix)", loose.first().title)
    }

    @Test
    fun searchBundleExtractsSongsCollectionsArtistsAndContinuation() {
        val root = JsonParser.`object`().from(searchJson)
        val bundle = YouTubeMusicInnertube.parseSearchBundle(root)

        assertEquals(1, bundle.songs.size)
        assertEquals("SEARCH_CONT_1", bundle.continuationToken)
        assertEquals(2, bundle.collections.size)
        assertTrue(bundle.collections.any { it.isAlbum && it.browseId == "MPREalbum1" })
        assertTrue(bundle.collections.any { !it.isAlbum && it.browseId == "VLplaylist1" })
        assertTrue(bundle.artists.any { it.name == "Arijit Singh" })
    }

    @Test
    fun localizedSongLabelIsNeverUsedAsArtistAndChannelLinkIsPreserved() {
        val root = JsonParser.`object`().from(localizedSubtitleJson)
        val songs = YouTubeMusicInnertube.parseSearchOrBrowseSongsJson(root, relaxed = true)

        assertEquals(2, songs.size)
        val linked = songs.first { it.id == "vid00000001" }
        assertEquals("Arijit Singh", linked.artist)
        assertEquals("https://music.youtube.com/channel/UCartist1", linked.artistUrl)
        assertEquals("Kesariya (Album)", linked.album)
        assertEquals(204L, linked.durationSec)

        val unlinked = songs.first { it.id == "vid00000002" }
        assertEquals("Kumar Sanu", unlinked.artist)
        assertEquals(null, unlinked.artistUrl)
        assertEquals(30L, unlinked.durationSec)
    }

    @Test
    fun everyCreditedArtistGetsItsOwnNameAndChannelLink() {
        val root = JsonParser.`object`().from(multiArtistSubtitleJson)
        val song = YouTubeMusicInnertube.parseSearchOrBrowseSongsJson(root, relaxed = true).single()

        assertEquals("Artist One", song.artist)
        assertEquals("https://music.youtube.com/channel/UCartist1", song.artistUrl)
        assertEquals(3, song.artistCredits.size)
        assertEquals(
            listOf("Artist One", "Artist Two", "Artist Three"),
            song.artistCredits.map { it.name },
        )
        assertEquals(
            listOf(
                "https://music.youtube.com/channel/UCartist1",
                "https://music.youtube.com/channel/UCartist2",
                "https://music.youtube.com/channel/UCartist3",
            ),
            song.artistCredits.map { it.url },
        )
    }
}
