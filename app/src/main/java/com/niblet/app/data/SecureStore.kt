package com.niblet.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Stores credentials and other secrets using Android Keystore-backed encryption.
 *
 * Security policy: if encrypted storage cannot be opened, fail closed. Never write
 * secrets to an unencrypted SharedPreferences file as a fallback.
 */
object SecureStore {
    private const val PREFS = "niblet_secure"
    private const val LEGACY_FALLBACK_PREFS = "${PREFS}_fallback"
    private val lock = Any()

    @Volatile
    private var cachedPreferences: SharedPreferences? = null

    class StorageException(message: String, cause: Throwable? = null) :
        IllegalStateException(message, cause)

    private fun prefs(ctx: Context): SharedPreferences = synchronized(lock) {
        cachedPreferences?.let { return@synchronized it }

        val appContext = ctx.applicationContext
        val encrypted = try {
            val key = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                PREFS,
                key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            throw StorageException(
                "Encrypted credential storage is unavailable. No plaintext fallback was used.",
                e
            )
        }

        migrateLegacyFallback(appContext, encrypted)
        cachedPreferences = encrypted
        encrypted
    }

    /**
     * One-time compatibility migration for values written by older versions when
     * encrypted storage failed. Values are copied into encrypted preferences first;
     * the legacy plaintext file is cleared only after the encrypted commit succeeds.
     */
    private fun migrateLegacyFallback(
        context: Context,
        encrypted: SharedPreferences
    ) {
        val legacy = context.getSharedPreferences(LEGACY_FALLBACK_PREFS, Context.MODE_PRIVATE)
        val values = legacy.all
        if (values.isEmpty()) return

        val editor = encrypted.edit()
        for ((key, value) in values) {
            val secret = value as? String ?: throw StorageException(
                "Legacy credential storage contains an unsupported value; migration was stopped."
            )
            // Never overwrite a value already present in encrypted storage.
            if (!encrypted.contains(key)) editor.putString(key, secret)
        }

        if (!editor.commit()) {
            throw StorageException(
                "Could not migrate legacy credentials into encrypted storage. Original data was retained."
            )
        }
        if (!legacy.edit().clear().commit()) {
            throw StorageException(
                "Credentials were encrypted, but the old plaintext copy could not be cleared."
            )
        }
    }

    /** Saves a group of values in one encrypted preferences transaction. */
    fun putAll(ctx: Context, values: Map<String, String>) {
        if (values.isEmpty()) return
        val editor = prefs(ctx).edit()
        values.forEach { (key, value) -> editor.putString(key, value) }
        if (!editor.commit()) {
            throw StorageException("Could not persist encrypted credentials.")
        }
    }

    fun put(ctx: Context, key: String, value: String) = putAll(ctx, mapOf(key to value))

    fun get(ctx: Context, key: String): String = prefs(ctx).getString(key, "") ?: ""

    fun removeAll(ctx: Context, keys: Collection<String>) {
        if (keys.isEmpty()) return
        val editor = prefs(ctx).edit()
        keys.forEach { editor.remove(it) }
        if (!editor.commit()) {
            throw StorageException("Could not remove encrypted credentials.")
        }
    }

    fun remove(ctx: Context, key: String) = removeAll(ctx, listOf(key))
}
