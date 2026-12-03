package com.ed.edqiu.backup.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EncryptedMediaFileCodecTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun roundTripsAcrossChunkBoundary() {
        val plain = temp.newFile("source.mp4").apply {
            writeBytes(ByteArray(1024 * 1024 + 37) { (it % 251).toByte() })
        }
        val encrypted = temp.newFile("remote.eqm")
        val restored = temp.newFile("restored.mp4")

        EncryptedMediaFileCodec.encryptFile("correct horse battery staple", plain, encrypted)
        EncryptedMediaFileCodec.decryptFile("correct horse battery staple", encrypted, restored)

        assertArrayEquals(plain.readBytes(), restored.readBytes())
        assertFalse(String(encrypted.readBytes().take(64).toByteArray()).contains("source.mp4"))
    }

    @Test fun masterKeyModeRoundTripsAndRejectsWrongKey() {
        val plain = temp.newFile("source.mp4").apply { writeBytes(ByteArray(256 * 1024 + 7) { (it * 3).toByte() }) }
        val encrypted = temp.newFile("remote.eqm")
        val restored = temp.newFile("restored.mp4")
        val master = MediaSyncKeyEnvelope.create("shared recovery passphrase").masterKey
        val wrongMaster = MediaSyncKeyEnvelope.create("different recovery passphrase").masterKey

        EncryptedMediaFileCodec.encryptFileWithMasterKey(master, plain, encrypted)
        EncryptedMediaFileCodec.decryptFileWithMasterKey(master, encrypted, restored)
        assertArrayEquals(plain.readBytes(), restored.readBytes())
        try {
            EncryptedMediaFileCodec.decryptFileWithMasterKey(wrongMaster, encrypted, restored)
            throw AssertionError("wrong master key must fail")
        } catch (_: SecurityException) {
            assertFalse(restored.exists())
        }
    }

    @Test fun rejectsWrongPassphraseAndDeletesPartialPlaintext() {
        val plain = temp.newFile("source.jpg").apply { writeBytes(ByteArray(64 * 1024) { it.toByte() }) }
        val encrypted = temp.newFile("object.eqm")
        val target = temp.newFile("target.jpg")
        EncryptedMediaFileCodec.encryptFile("first passphrase", plain, encrypted)

        try {
            EncryptedMediaFileCodec.decryptFile("wrong passphrase", encrypted, target)
            throw AssertionError("wrong passphrase must fail")
        } catch (_: SecurityException) {
            assertFalse(target.exists())
        }
    }

    @Test fun rejectsTamperedChunkAndTruncatedCiphertext() {
        val plain = temp.newFile("source.mp4").apply { writeBytes(ByteArray(128 * 1024) { (it * 7).toByte() }) }
        val encrypted = temp.newFile("object.eqm")
        val target = temp.newFile("target.mp4")
        EncryptedMediaFileCodec.encryptFile("a sufficiently long recovery phrase", plain, encrypted)

        val original = encrypted.readBytes()
        val changed = original.copyOf().apply { this[this.lastIndex - 20] = (this[this.lastIndex - 20].toInt() xor 1).toByte() }
        encrypted.writeBytes(changed)
        try {
            EncryptedMediaFileCodec.decryptFile("a sufficiently long recovery phrase", encrypted, target)
            throw AssertionError("tampering must fail authentication")
        } catch (_: SecurityException) {
            assertFalse(target.exists())
        }

        encrypted.writeBytes(original.copyOf(original.size - 3))
        try {
            EncryptedMediaFileCodec.decryptFile("a sufficiently long recovery phrase", encrypted, target)
            throw AssertionError("truncation must fail")
        } catch (_: Exception) {
            assertFalse(target.exists())
        }
    }

    @Test fun emptyFileStillAuthenticatesItsHeader() {
        val plain = temp.newFile("empty.png")
        val encrypted = temp.newFile("empty.eqm")
        val restored = temp.newFile("restored.png")
        EncryptedMediaFileCodec.encryptFile("empty-file recovery phrase", plain, encrypted)
        EncryptedMediaFileCodec.decryptFile("empty-file recovery phrase", encrypted, restored)
        assertTrue(restored.exists())
        assertTrue(restored.length() == 0L)
    }
}
