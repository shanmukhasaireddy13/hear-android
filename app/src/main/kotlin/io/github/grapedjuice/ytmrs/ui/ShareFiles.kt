package io.github.grapedjuice.ytmrs.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Files the app hands to another app through Android's share sheet. Each is written to a folder
 * of its own under `share` in the cache, the only place the app's FileProvider opens to others,
 * and goes after an hour, once whatever it was shared to has read it.
 */
object ShareFiles {
    private const val KEPT_MS = 60L * 60 * 1000

    /** An empty file called [name] to write to and then share. Not on the main thread. */
    fun make(context: Context, name: String): File {
        val folder = File(context.cacheDir, "share")
        val now = System.currentTimeMillis()
        folder.listFiles()?.filter { now - it.lastModified() > KEPT_MS }?.forEach { it.deleteRecursively() }
        val own = File(folder, now.toString()).apply { mkdirs() }
        return File(own, name)
    }

    /** The address another app reads [file] at, once it is given the right to. */
    fun uri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    /** Opens the share sheet with [file], a [type]. */
    fun send(context: Context, file: File, type: String, title: String) {
        val uri = uri(context, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            this.type = type
            putExtra(Intent.EXTRA_STREAM, uri)
            // For the share sheet's preview, and the right to read the file for the app that is picked.
            clipData = ClipData.newRawUri(title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}
