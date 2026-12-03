package com.ed.edqiu.downloader

/** X CDN image URL policy: request the original rendition and retain the real image extension. */
internal object TweetImageSourcePolicy {
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "avif")
    private val formatParameter = Regex("[?&]format=([a-zA-Z0-9]+)")
    private val nameParameter = Regex("([?&])name=[^&]*")

    fun originalUrl(url: String): String {
        val fragmentStart = url.indexOf('#')
        val address = if (fragmentStart >= 0) url.substring(0, fragmentStart) else url
        val fragment = if (fragmentStart >= 0) url.substring(fragmentStart) else ""
        val originalAddress = if (nameParameter.containsMatchIn(address)) {
            nameParameter.replace(address) { match -> "${match.groupValues[1]}name=orig" }
        } else {
            val separator = if ('?' in address) '&' else '?'
            "$address${separator}name=orig"
        }
        return originalAddress + fragment
    }

    fun extension(url: String): String {
        val withoutFragment = url.substringBefore('#')
        val format = formatParameter.find(withoutFragment)?.groupValues?.getOrNull(1)?.lowercase()
        if (format != null && format in imageExtensions) return format

        val path = withoutFragment.substringBefore('?')
        val ext = path.substringAfterLast('.', "jpg").lowercase()
        return ext.takeIf { it in imageExtensions } ?: "jpg"
    }
}