package com.niblet.app.data.source

import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.UserInfo
import java.security.MessageDigest

/** SHA-256 host-key pinning for one configured SFTP endpoint. */
internal object SftpHostKeyPin {
    fun fingerprint(publicKey: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKey)
        return "SHA256:" + encodeBase64WithoutPadding(digest)
    }

    private fun encodeBase64WithoutPadding(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val output = StringBuilder((bytes.size * 4 + 2) / 3)
        var index = 0
        while (index < bytes.size) {
            val first = bytes[index++].toInt() and 0xff
            val hasSecond = index < bytes.size
            val second = if (hasSecond) bytes[index++].toInt() and 0xff else 0
            val hasThird = index < bytes.size
            val third = if (hasThird) bytes[index++].toInt() and 0xff else 0
            output.append(alphabet[first ushr 2])
            output.append(alphabet[((first and 0x03) shl 4) or (second ushr 4)])
            if (hasSecond) output.append(alphabet[((second and 0x0f) shl 2) or (third ushr 6)])
            if (hasThird) output.append(alphabet[third and 0x3f])
        }
        return output.toString()
    }

    fun normalize(value: String): String = value.trim()
        .removePrefix("SHA256:")
        .trimEnd('=')

    fun isValid(value: String): Boolean =
        normalize(value).matches(Regex("[A-Za-z0-9+/]{43}"))

    fun matches(expected: String, publicKey: ByteArray): Boolean =
        normalize(expected).isNotBlank() &&
            normalize(expected) == normalize(fingerprint(publicKey))
}

/**
 * JSch repository that accepts only the explicitly configured SHA-256 key pin.
 * It deliberately does not learn or trust unknown keys automatically.
 */
internal class PinnedHostKeyRepository(private val expectedFingerprint: String) : HostKeyRepository {
    init {
        require(SftpHostKeyPin.isValid(expectedFingerprint)) {
            "A valid OpenSSH SHA-256 host-key fingerprint is required"
        }
    }

    override fun check(host: String, key: ByteArray): Int =
        if (SftpHostKeyPin.matches(expectedFingerprint, key)) HostKeyRepository.OK
        else HostKeyRepository.CHANGED

    override fun add(hostkey: HostKey, ui: UserInfo?) = Unit
    override fun remove(host: String, type: String) = Unit
    override fun remove(host: String, type: String, key: ByteArray) = Unit
    override fun getKnownHostsRepositoryID(): String = "Niblet pinned SFTP host key"
    override fun getHostKey(): Array<HostKey> = emptyArray()
    override fun getHostKey(host: String, type: String): Array<HostKey> = emptyArray()
}
