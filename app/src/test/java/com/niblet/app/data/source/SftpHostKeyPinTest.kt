package com.niblet.app.data.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SftpHostKeyPinTest {
    @Test fun normalizesOpenSshSha256Fingerprint() {
        assertEquals("AbCdEf0123", SftpHostKeyPin.normalize(" SHA256:AbCdEf0123== "))
    }

    @Test fun computesOpenSshCompatibleSha256Fingerprint() {
        assertEquals(
            "SHA256:ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0",
            SftpHostKeyPin.fingerprint("abc".toByteArray())
        )
    }

    @Test fun validatesOnlySha256FingerprintTokens() {
        assertTrue(SftpHostKeyPin.isValid("SHA256:ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0"))
        assertFalse(SftpHostKeyPin.isValid("MD5:00:11:22"))
        assertFalse(SftpHostKeyPin.isValid(""))
    }

    @Test fun matchesOnlyThePinnedPublicKey() {
        val key = "abc".toByteArray()
        val fingerprint = SftpHostKeyPin.fingerprint(key)
        assertTrue(SftpHostKeyPin.matches(fingerprint, key))
        assertFalse(SftpHostKeyPin.matches("SHA256:wrong", key))
    }

    @Test fun repositoryAcceptsOnlyTheConfiguredKey() {
        val trustedKey = "server public key".toByteArray()
        val repository = PinnedHostKeyRepository(SftpHostKeyPin.fingerprint(trustedKey))
        assertEquals(com.jcraft.jsch.HostKeyRepository.OK, repository.check("server", trustedKey))
        assertEquals(
            com.jcraft.jsch.HostKeyRepository.CHANGED,
            repository.check("server", "different key".toByteArray())
        )
    }

    @Test fun repositoryRejectsMissingPin() {
        assertThrows(IllegalArgumentException::class.java) {
            PinnedHostKeyRepository("  ")
        }
    }
}
