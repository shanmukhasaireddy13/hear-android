package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import io.github.grapedjuice.ytmrs.innertube.scrobble.Credentials
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Where the scrobbling sign-ins and the list of audio sources are kept, one small file each, as
 * the account's session is ([SessionVault]): encrypted with AES-GCM under a key that only the
 * Android Keystore holds, in the no-backup folder. Every call reads or writes the disk: call it
 * off the main thread.
 */
class SecretVault(context: Context) : Credentials {
    private val app = context.applicationContext

    private fun file(name: String) = File(app.noBackupFilesDir, "secret-$name.bin")

    override fun get(name: String): Stored<ByteArray> {
        val file = file(name)
        if (!file.exists()) return Stored.None
        return orWithoutKeystore(Stored.Unreadable, { Log.w(TAG, "a saved secret could not be read: $it") }) {
            val bytes = file.readBytes()
            if (bytes.size <= IV) return Stored.None
            val cipher = Cipher.getInstance(TRANSFORM)
            // A key that is gone (the app's data cleared by the system) leaves a file nothing can read.
            cipher.init(Cipher.DECRYPT_MODE, key(create = false) ?: return Stored.None, GCMParameterSpec(128, bytes, 0, IV))
            Stored.Found(cipher.doFinal(bytes, IV, bytes.size - IV))
        }
    }

    override fun set(name: String, secret: ByteArray): Boolean = orWithoutKeystore(false, { Log.w(TAG, "a secret could not be saved: $it") }) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val sealed = cipher.iv + cipher.doFinal(secret)
        val file = file(name)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(sealed)
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw IOException("rename")
        }
        true
    }

    override fun delete(name: String) {
        val file = file(name)
        file.delete()
        File(file.parentFile, "${file.name}.tmp").delete()
    }

    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val TAG = "aeri"
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "ytmrs.connections"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
