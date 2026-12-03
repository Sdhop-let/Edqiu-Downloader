package com.ed.edqiu.downloader

import org.junit.Assert.assertEquals
import org.junit.Test

class TweetImageSourcePolicyTest {
    @Test fun requestsOriginalXImageByReplacingOnlyNameParameter() {
        assertEquals(
            "https://pbs.twimg.com/media/abc.jpg?format=jpg&name=orig",
            TweetImageSourcePolicy.originalUrl("https://pbs.twimg.com/media/abc.jpg?format=jpg&name=small")
        )
        assertEquals(
            "https://pbs.twimg.com/media/abc.jpg?username=creator&name=orig",
            TweetImageSourcePolicy.originalUrl("https://pbs.twimg.com/media/abc.jpg?username=creator")
        )
    }

    @Test fun putsOriginalParameterBeforeFragmentAndRetainsSourceExtension() {
        assertEquals(
            "https://pbs.twimg.com/media/abc.webp?name=orig#preview",
            TweetImageSourcePolicy.originalUrl("https://pbs.twimg.com/media/abc.webp#preview")
        )
        assertEquals("webp", TweetImageSourcePolicy.extension("https://pbs.twimg.com/media/abc.webp#preview"))
        assertEquals("avif", TweetImageSourcePolicy.extension("https://pbs.twimg.com/media/abc.jpg?format=avif&name=orig"))
    }
}
