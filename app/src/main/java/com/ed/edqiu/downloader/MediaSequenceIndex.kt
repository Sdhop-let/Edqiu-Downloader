package com.ed.edqiu.downloader

import org.json.JSONObject

/** Canonical full-post order; FXTwitter's `media.all` already interleaves photos and videos. */
internal fun orderedTweetMediaCandidates(tweet: JSONObject): List<JSONObject> {
    val media = tweet.optJSONObject("media") ?: JSONObject()
    val canonical = media.optJSONArray("all")
    if (canonical != null && canonical.length() > 0) {
        return (0 until canonical.length()).mapNotNull { canonical.optJSONObject(it) }
    }
    return buildList {
        addAll(media.objects("videos"))
        addAll(media.objects("photos"))
        addAll(media.objects("images"))
        addAll(tweet.objects("media_extended"))
        tweet.optJSONObject("extended_entities")?.let { addAll(it.objects("media")) }
        tweet.optJSONObject("entities")?.let { addAll(it.objects("media")) }
    }
}

private fun JSONObject.objects(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}

/** One-based positions of videos within the post-wide ordered media sequence. */
internal fun videoIndicesInMediaSequence(isVideoByMediaIndex: List<Boolean>): List<Int> =
    isVideoByMediaIndex.mapIndexedNotNull { index, isVideo -> if (isVideo) index + 1 else null }

/** yt-dlp emits only video files; align output ordinals to the full-post sequence when complete. */
internal fun mediaIndexForYtdlpOutput(
    videoMediaIndices: List<Int>,
    outputOrdinal: Int,
    outputCount: Int,
): Int =
    if (videoMediaIndices.size == outputCount) videoMediaIndices[outputOrdinal]
    else outputOrdinal + 1
