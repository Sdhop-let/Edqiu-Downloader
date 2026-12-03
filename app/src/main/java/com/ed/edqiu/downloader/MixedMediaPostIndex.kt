package com.ed.edqiu.downloader

import org.json.JSONObject

/** Deterministic one-based media indices shared by FXTwitter direct and yt-dlp video-only paths. */
internal fun canonicalPostMediaItems(tweet: JSONObject): List<JSONObject> {
    val media = tweet.optJSONObject("media") ?: JSONObject()
    val all = media.optJSONArray("all")
    if (all != null && all.length() > 0) {
        return (0 until all.length()).mapNotNull { all.optJSONObject(it) }
    }
    return buildList {
        fun append(key: String) {
            val array = media.optJSONArray(key) ?: return
            addAll((0 until array.length()).mapNotNull { array.optJSONObject(it) })
        }
        append("videos")
        append("photos")
        append("images")
        val extended = tweet.optJSONArray("media_extended")
        if (extended != null) addAll((0 until extended.length()).mapNotNull { extended.optJSONObject(it) })
        listOf("extended_entities", "entities").forEach { key ->
            val arr = tweet.optJSONObject(key)?.optJSONArray("media")
            if (arr != null) addAll((0 until arr.length()).mapNotNull { arr.optJSONObject(it) })
        }
    }
}

/** If upstream supplied a complete video map, convert yt-dlp video-only ordinals to post-wide slots. */
internal fun ytdlpOutputMediaIndex(videoIndices: List<Int>, ordinal: Int, outputCount: Int): Int =
    if (outputCount == videoIndices.size && ordinal in videoIndices.indices) videoIndices[ordinal]
    else ordinal + 1
