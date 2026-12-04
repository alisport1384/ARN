package studio.cluvex.aether.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed AES-256-GCM file vault for sealing engine identity files at rest.
 *
 * Uses its own AndroidKeyStore alias (`aether_file_vault_v1`), distinct from
 * [studio.cluvex.aether.data.SecretStore] (`aether_secret_v1`) and BigRocket's
 * `SecureTextCipher` (`bigrocket_config_key_v1`).
 */
object KeyVault {

    const val IV_LEN = 12

    val available: Boolean
        get() = key() != null

    fun seal(plain: ByteArray): ByteArray? {
        val secret = key() ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secret)
            cipher.iv + cipher.doFinal(plain)
        }.getOrNull()
    }

    fun open(blob: ByteArray): ByteArray? {
        if (blob.size <= IV_LEN) return null
        val secret = key() ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secret,
                GCMParameterSpec(TAG_BITS, blob, 0, IV_LEN),
            )
            cipher.doFinal(blob, IV_LEN, blob.size - IV_LEN)
        }.getOrNull()
    }

    private fun key(): SecretKey? {
        cached?.let { return it }
        if (broken) return null
        synchronized(this) {
            cached?.let { return it }
            if (broken) return null
            val secret = runCatching { loadOrCreate() }.getOrNull()
            if (secret == null) {
                broken = true
                return null
            }
            cached = secret
            return secret
        }
    }

    private fun loadOrCreate(): SecretKey {
        val ks = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    @Volatile
    private var cached: SecretKey? = null

    @Volatile
    private var broken = false

    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "aether_file_vault_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
}
