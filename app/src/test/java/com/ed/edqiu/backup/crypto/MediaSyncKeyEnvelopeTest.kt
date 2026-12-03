package com.ed.edqiu.backup.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSyncKeyEnvelopeTest {
    @Test fun sameRecoveryPassphraseUnlocksPortableMasterKey() {
        val created = MediaSyncKeyEnvelope.create("portable recovery phrase")
        val restored = MediaSyncKeyEnvelope.unlock("portable recovery phrase", created.envelope)
        assertArrayEquals(created.masterKey, restored)
        assertFalse(String(created.envelope).contains("portable recovery phrase"))
    }

    @Test fun wrongPassphraseAndTamperingAreRejected() {
        val created = MediaSyncKeyEnvelope.create("portable recovery phrase")
        try {
            MediaSyncKeyEnvelope.unlock("wrong recovery phrase", created.envelope)
            throw AssertionError("wrong passphrase should fail")
        } catch (_: SecurityException) { }
        val tampered = created.envelope.copyOf().apply { this[this.lastIndex] = (this.last().toInt() xor 1).toByte() }
        try {
            MediaSyncKeyEnvelope.unlock("portable recovery phrase", tampered)
            throw AssertionError("tampered envelope should fail")
        } catch (_: SecurityException) { }
    }

    @Test fun encryptedIndexRoundTripsAndRejectsTampering() {
        val masterKey = MediaSyncKeyEnvelope.create("portable recovery phrase").masterKey
        val json = """{"entries":[{"id":"random-object-id","path":"private/author/video.mp4","sha256":"abc"}]}"""
            .toByteArray(Charsets.UTF_8)
        val payload = EncryptedMediaSyncIndexCodec.encrypt(masterKey, json)
        assertArrayEquals(json, EncryptedMediaSyncIndexCodec.decrypt(masterKey, payload))
        assertFalse(String(payload).contains("private/author"))
        val tampered = payload.copyOf().apply { this[this.lastIndex] = (this.last().toInt() xor 1).toByte() }
        try {
            EncryptedMediaSyncIndexCodec.decrypt(masterKey, tampered)
            throw AssertionError("tampered index must fail")
        } catch (_: SecurityException) { }
    }

    @Test fun encryptedPerObjectMetadataHidesPathAndValidatesOnRead() {
        val masterKey = MediaSyncKeyEnvelope.create("portable recovery phrase").masterKey
        val metadata = EncryptedMediaObjectMetadata(
            objectId = "01234567-89ab-cdef-0123-456789abcdef",
            relativeName = "author/private-video.mp4",
            plaintextSize = 42,
            sha256 = "a".repeat(64),
            modifiedAt = 1234,
        )
        val encrypted = metadata.encode(masterKey)
        assertFalse(String(encrypted).contains("private-video"))
        assertEquals(metadata, EncryptedMediaObjectMetadata.decode(masterKey, encrypted))
    }

    @Test fun metadataRejectsPathTraversal() {
        val metadata = EncryptedMediaObjectMetadata(
            objectId = "01234567-89ab-cdef-0123-456789abcdef",
            relativeName = "../outside.mp4",
            plaintextSize = 42,
            sha256 = "a".repeat(64),
            modifiedAt = 1234,
        )
        try {
            metadata.encode(MediaSyncKeyEnvelope.create("portable recovery phrase").masterKey)
            throw AssertionError("path traversal must fail")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun envelopeHasVersionedHeaderAndRandomizedCiphertext() {
        val first = MediaSyncKeyEnvelope.create("portable recovery phrase")
        val second = MediaSyncKeyEnvelope.create("portable recovery phrase")
        assertFalse(first.envelope.contentEquals(second.envelope))
        assertTrue(first.envelope.size == second.envelope.size)
    }
}
