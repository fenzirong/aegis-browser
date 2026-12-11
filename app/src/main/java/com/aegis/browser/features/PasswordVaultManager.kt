package com.aegis.browser.features

import android.content.Context
import android.util.Base64
import androidx.security.crypto.MasterKey
import com.aegis.browser.data.db.CredentialDao
import com.aegis.browser.data.model.SavedCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted password vault on top of [CredentialDao].
 *
 * Security model:
 *  - The AES-256-GCM data key never leaves the Android keystore. It is created
 *    and owned by [MasterKey] (alias `aegis_password_vault`), so the raw key
 *    bytes are not readable even from inside the app process.
 *  - Every password is sealed with a fresh 12-byte IV. The stored blob is
 *    `Base64(version || ivLength || iv || ciphertext || tag)`; [SavedCredential]
 *    only ever holds that opaque string.
 *  - Decryption is best-effort: a key rotation, keystore reset or corrupted row
 *    yields `null` instead of throwing, so the UI can show "password
 *    unavailable" and keep the rest of the vault usable.
 */
class PasswordVaultManager(
    context: Context,
    private val credentialDao: CredentialDao,
) {

    private val appContext: Context = context.applicationContext

    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    /** Keystore-backed AES-256 key; created lazily on first vault access. */
    private val masterKey: MasterKey by lazy {
        MasterKey.Builder(appContext, DEFAULT_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
    }

    // ---------------------------------------------------------------------
    // Vault API
    // ---------------------------------------------------------------------

    /**
     * Encrypts [plainPassword] and upserts it for [origin] / [username].
     *
     * Re-saving an existing origin+username pair keeps the original row id so
     * the vault stays stable for autofill heuristics.
     */
    suspend fun saveCredential(
        origin: String,
        username: String,
        plainPassword: String,
    ): SavedCredential = withContext(Dispatchers.IO) {
        val originKey = originKey(origin)
        require(originKey.isNotEmpty()) { "origin must not be blank" }
        require(username.isNotBlank()) { "username must not be blank" }
        require(plainPassword.isNotEmpty()) { "plainPassword must not be empty" }

        val encrypted = encrypt(plainPassword)
        val existing = credentialDao.getByOriginAndUsername(originKey, username)
        val credential = SavedCredential(
            id = existing?.id ?: UUID.randomUUID().toString(),
            origin = originKey,
            username = username,
            encryptedPassword = encrypted,
            updatedAt = System.currentTimeMillis(),
        )
        credentialDao.upsert(credential)
        credential
    }

    /** All vault rows for [origin]; still encrypted, decrypt per row on demand. */
    suspend fun getCredentialsForOrigin(origin: String): List<SavedCredential> =
        withContext(Dispatchers.IO) {
            credentialDao.observeByOrigin(originKey(origin)).first()
        }

    /** Convenience: origin rows already decrypted, skipping unreadable entries. */
    suspend fun getDecryptedForOrigin(origin: String): List<PlainCredential> =
        getCredentialsForOrigin(origin).mapNotNull { credential ->
            decryptPassword(credential)?.let {
                PlainCredential(
                    username = credential.username,
                    password = it,
                    credentialId = credential.id,
                )
            }
        }

    /** Decrypts one row; `null` when the blob is corrupted or the key is gone. */
    fun decryptPassword(credential: SavedCredential): String? = runCatching {
        val raw = Base64.decode(credential.encryptedPassword, Base64.NO_WRAP)
        if (raw.size < HEADER_SIZE + MIN_CIPHERTEXT_SIZE) return@runCatching null

        val version = raw[0].toInt() and 0xFF
        if (version != PAYLOAD_VERSION) return@runCatching null

        val ivLength = raw[1].toInt() and 0xFF
        if (ivLength !in MIN_IV_LENGTH..MAX_IV_LENGTH) return@runCatching null
        if (raw.size < HEADER_SIZE + ivLength + MIN_CIPHERTEXT_SIZE) return@runCatching null

        val iv = raw.copyOfRange(HEADER_SIZE, HEADER_SIZE + ivLength)
        val ciphertext = raw.copyOfRange(HEADER_SIZE + ivLength, raw.size)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrNull()

    /** Removes one vault row by id. */
    suspend fun deleteCredential(id: String) = withContext(Dispatchers.IO) {
        credentialDao.deleteById(id)
    }

    /** Removes every row for an origin (used by "clear data for this site"). */
    suspend fun deleteCredentialsForOrigin(origin: String) = withContext(Dispatchers.IO) {
        credentialDao.deleteByOrigin(originKey(origin))
    }

    /** True when the vault already stores a password for origin + username. */
    suspend fun hasCredential(origin: String, username: String): Boolean =
        withContext(Dispatchers.IO) {
            credentialDao.getByOriginAndUsername(originKey(origin), username) != null
        }

    // ---------------------------------------------------------------------
    // Crypto internals
    // ---------------------------------------------------------------------

    private fun secretKey(): SecretKey {
        ensureMasterKey()
        return keyStore.getKey(DEFAULT_KEY_ALIAS, null) as? SecretKey
            ?: throw GeneralSecurityException("AES key '$DEFAULT_KEY_ALIAS' is unavailable")
    }

    /** Building the [MasterKey] creates the keystore entry when it is missing. */
    private fun ensureMasterKey() {
        checkNotNull(masterKey)
    }

    private fun encrypt(plainPassword: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        if (iv.size !in MIN_IV_LENGTH..MAX_IV_LENGTH) {
            throw GeneralSecurityException("Unexpected GCM IV length ${iv.size}")
        }
        val ciphertext = cipher.doFinal(plainPassword.toByteArray(Charsets.UTF_8))

        val payload = ByteArray(HEADER_SIZE + iv.size + ciphertext.size)
        payload[0] = PAYLOAD_VERSION.toByte()
        payload[1] = iv.size.toByte()
        iv.copyInto(destination = payload, destinationOffset = HEADER_SIZE)
        ciphertext.copyInto(destination = payload, destinationOffset = HEADER_SIZE + iv.size)
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    // ---------------------------------------------------------------------
    // Value types
    // ---------------------------------------------------------------------

    /** A decrypted credential, held only for the duration of one autofill. */
    data class PlainCredential(
        val username: String,
        val password: String,
        val credentialId: String,
    )

    companion object {

        /** Keystore alias used by [MasterKey]. */
        const val DEFAULT_KEY_ALIAS: String = "aegis_password_vault"

        /** Smallest accepted custom password length. */
        const val MIN_PASSWORD_LENGTH: Int = 8

        /** Largest accepted custom password length. */
        const val MAX_PASSWORD_LENGTH: Int = 128

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val PAYLOAD_VERSION = 1
        private const val HEADER_SIZE = 2
        private const val MIN_IV_LENGTH = 12
        private const val MAX_IV_LENGTH = 16

        /** A GCM tag is 16 bytes — anything shorter cannot be a valid blob. */
        private const val MIN_CIPHERTEXT_SIZE = TAG_BITS / 8

        // Ambiguous glyphs (I, l, 1, O, 0) are excluded so the generated
        // password stays typeable from a phone keyboard.
        private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
        private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        private const val DIGITS = "23456789"
        private const val SYMBOLS = "!@#\$%^&*()-_=+[]{};:,.<>?"

        private val RANDOM = SecureRandom()

        /**
         * Generates a [length]-character password from a mixed alphabet.
         *
         * Each class (lower / upper / digit / symbol) appears at least once, and
         * the result is Fisher-Yates shuffled with [SecureRandom] so those
         * guaranteed characters are not positionally predictable. Length is
         * clamped to [MIN_PASSWORD_LENGTH]..[MAX_PASSWORD_LENGTH].
         */
        fun generateStrongPassword(length: Int = 16): String {
            val size = length.coerceIn(MIN_PASSWORD_LENGTH, MAX_PASSWORD_LENGTH)
            val alphabet = LOWER + UPPER + DIGITS + SYMBOLS
            val chars = CharArray(size)

            var index = 0
            for (pool in listOf(LOWER, UPPER, DIGITS, SYMBOLS)) {
                if (index >= size) break
                chars[index++] = pool[RANDOM.nextInt(pool.length)]
            }
            while (index < size) {
                chars[index++] = alphabet[RANDOM.nextInt(alphabet.length)]
            }

            for (i in size - 1 downTo 1) {
                val j = RANDOM.nextInt(i + 1)
                val swap = chars[i]
                chars[i] = chars[j]
                chars[j] = swap
            }
            return String(chars)
        }

        /** Canonical vault key for an origin: lowercase, no trailing slash. */
        fun originKey(origin: String): String = origin.trim().lowercase(Locale.ROOT).trimEnd('/')
    }
}
