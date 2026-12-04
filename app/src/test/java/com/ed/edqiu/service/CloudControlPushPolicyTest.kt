package com.ed.edqiu.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudControlPushPolicyTest {
    @Test
    fun acceptsOnlyCloudInvalidationMessagesWithACommitRevision() {
        val event = CloudControlPushPolicy.parse(
            mapOf(
                "type" to CloudControlPushPolicy.EVENT_TYPE,
                "revision" to "837377fd86d7f7d7a064b1905ef346121e592751",
            ),
        )
        assertEquals("837377fd86d7f7d7a064b1905ef346121e592751", event?.revision)
    }

    @Test
    fun rejectsUnknownTypesMissingRevisionsAndMalformedRevisions() {
        assertNull(CloudControlPushPolicy.parse(mapOf("type" to "other", "revision" to "abcdef0")))
        assertNull(CloudControlPushPolicy.parse(mapOf("type" to CloudControlPushPolicy.EVENT_TYPE)))
        assertNull(
            CloudControlPushPolicy.parse(
                mapOf("type" to CloudControlPushPolicy.EVENT_TYPE, "revision" to "not-a-commit"),
            ),
        )
    }
}
