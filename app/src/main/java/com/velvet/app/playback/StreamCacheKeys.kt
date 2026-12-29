package com.velvet.app.playback

import java.util.concurrent.ConcurrentHashMap

object StreamCacheKeys {
    const val VERSION = "v4"
    fun clean(rendition: String) = rendition.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
    fun key(id: String, rendition: String) = "$VERSION:$id:${clean(rendition)}"
    fun renditionOf(key: String?, id: String): String? {
        val prefix = "$VERSION:$id:"
        return if (key != null && key.startsWith(prefix)) key.removePrefix(prefix) else null
    }
}

/** A load that continues past byte 0 must keep the rendition it started with. */
class RenditionPin {
    private val pinned = ConcurrentHashMap<String, String>()
    fun admit(id: String, rendition: String, position: Long): Boolean {
        if (position == 0L) {
            pinned[id] = rendition
            return true
        }
        return pinned.getOrPut(id) { rendition } == rendition
    }
}
