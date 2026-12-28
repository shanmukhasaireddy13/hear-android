package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Where the signed-in session is kept: encrypted with AES-GCM under a key that only the
 * Android Keystore holds (it never leaves it), in a file in the no-backup folder. The file
 * is the 12-byte IV and then the ciphertext. Every call reads or writes the disk: call it
 * off the main thread.
 */
class SessionVault(context: Context) {
    private val app = context.applicationContext
    // Found on first use (off the main thread): the folder's lookup touches the disk.
    private val file by lazy { File(app.noBackupFilesDir, FILE) }

    fun load(): Stored<Session> {
        if (!file.exists()) return Stored.None
        return orWithoutKeystore(Stored.Unreadable, { Log.w(TAG, "the saved session could not be read: $it") }) {
            val bytes = file.readBytes()
            if (bytes.size <= IV) return Stored.None
            val cipher = Cipher.getInstance(TRANSFORM)
            // A key that is gone (the app's data cleared by the system) leaves a file nothing can read.
            cipher.init(Cipher.DECRYPT_MODE, key(create = false) ?: return Stored.None, GCMParameterSpec(128, bytes, 0, IV))
            Session.fromJson(String(cipher.doFinal(bytes, IV, bytes.size - IV)))?.let { Stored.Found(it) } ?: Stored.None
        }
    }

    /** False when it could not be saved. */
    fun save(s: Session): Boolean = orWithoutKeystore(false, { Log.w(TAG, "the session could not be saved: $it") }) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val sealed = cipher.iv + cipher.doFinal(s.toJson().toByteArray())
        val tmp = File(file.parentFile, "$FILE.tmp")
        tmp.writeBytes(sealed)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
        true
    }

    /** Sign out: the file and the key both go. */
    fun clear() {
        file.delete()
        File(file.parentFile, "$FILE.tmp").delete()
        // The file is what signs in; a key left behind opens nothing.
        orWithoutKeystore(Unit, { Log.w(TAG, "the session's key could not be deleted: $it") }) { keyStore().deleteEntry(ALIAS) }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(STORE).apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        (keyStore().getKey(ALIAS, null) as? SecretKey)?.let { return it }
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
        const val ALIAS = "ytmrs.session"
        const val FILE = "session.bin"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
