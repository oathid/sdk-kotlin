package dev.oathid.android

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.oathid.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.KeyStoreException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The secure store of the SDK on Android (SDK plan, section 6.2).
 *
 * An AES-256-GCM key in the Android Keystore encrypts each value. The encrypted values
 * are in the `SharedPreferences` file [name] of the app. The key never leaves the
 * Keystore, and the Keystore does not put it in a backup. Thus a value from a restored
 * backup cannot be decrypted: [read] then removes it and returns null, and the SDK
 * reports a signed-out state. A failure of the Keystore itself ([KeyStoreException])
 * does not remove the value: [read] throws it.
 *
 * The SDK does not use `EncryptedSharedPreferences`: Google deprecated
 * `androidx.security:security-crypto`.
 */
public class KeystoreSecureStore @JvmOverloads constructor(
    context: Context,
    private val name: String = DEFAULT_NAME,
) : SecureStore {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val alias = "$name.key"
    private val mutex = Mutex()

    override suspend fun read(key: String): String? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val stored = prefs.getString(key, null) ?: return@withContext null
            try {
                decrypt(key, stored)
            } catch (e: GeneralSecurityException) {
                // AEADBadTagException and the other decrypt failures: a value of a
                // different key, for example from a restored backup.
                if (e is KeyStoreException) throw e
                forget(key)
            } catch (e: UnreadableValueException) {
                forget(key)
            }
        }
    }

    override suspend fun write(key: String, value: String): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            val encrypted = encrypt(key, value)
            // commit, not apply: the value must be on the disk when the function returns (decision D-11).
            check(prefs.edit().putString(key, encrypted).commit()) { "store_write_failed" }
        }
    }

    override suspend fun delete(key: String): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            check(prefs.edit().remove(key).commit()) { "store_write_failed" }
        }
    }

    private fun forget(key: String): String? {
        prefs.edit().remove(key).commit()
        return null
    }

    /* The value has no key or no correct format. */
    private class UnreadableValueException : Exception()

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    /* "v1:" + base64(IV) + ":" + base64(ciphertext). The name of the value is the associated data. */
    private fun encrypt(key: String, value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        cipher.updateAAD(key.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return "v1:" + Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ciphertext, Base64.NO_WRAP)
    }

    private fun decrypt(key: String, stored: String): String {
        val parts = stored.split(':')
        if (parts.size != 3 || parts[0] != "v1") throw UnreadableValueException()
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val secret = keyStore.getKey(alias, null) as? SecretKey ?: throw UnreadableValueException()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val iv = runCatching { Base64.decode(parts[1], Base64.NO_WRAP) }.getOrNull() ?: throw UnreadableValueException()
        val data = runCatching { Base64.decode(parts[2], Base64.NO_WRAP) }.getOrNull() ?: throw UnreadableValueException()
        cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, iv))
        cipher.updateAAD(key.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(data), Charsets.UTF_8)
    }

    public companion object {
        /** The default name of the `SharedPreferences` file. */
        public const val DEFAULT_NAME: String = "dev.oathid.store"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
