/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime

/** The folder automatic backups go in, picked in Android's own picker. Off the main thread only. */
internal class BackupFolder(private val context: Context, private val tree: Uri) {
    private val resolver = context.contentResolver
    private val folder: Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    /** The folder's own name. */
    fun name(): String? = try {
        resolver.query(folder, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: Exception) {
        null
    }

    /**
     * Writes a file called [name] with [body]. It has another name until it is whole, so that a
     * backup cut off never counts as one; one that fails is deleted. A provider that can't rename
     * gets the name at once.
     */
    fun write(name: String, body: (OutputStream) -> Unit) = reaching {
        var file = create(BackupNames.partial(name))
        val renames = canRename(file)
        if (!renames) {
            delete(file)
            file = create(name)
        }
        try {
            (resolver.openOutputStream(file) ?: throw IOException("no stream")).use(body)
            if (renames) {
                file = DocumentsContract.renameDocument(resolver, file, name) ?: throw IOException("could not rename")
                val now = nameOf(file)
                if (now == null || !BackupNames.isBackup(now)) throw IOException("renamed to something else")
            }
        } catch (e: Exception) {
            delete(file)
            throw e
        }
    }

    /** Deletes the automatic backups past the newest [keep], and what a backup cut off left. Never fails: the new one is safe by now. */
    fun prune(keep: Int, now: LocalDateTime) {
        val files = try {
            list()
        } catch (e: Exception) {
            Log.w(TAG, "the backup folder could not be listed: ${e.javaClass.simpleName}")
            return
        }
        val names = files.map { it.first }
        val gone = (BackupNames.toDelete(names, keep) + BackupNames.leftovers(names, now)).toSet()
        for ((name, uri) in files) if (name in gone) delete(uri)
    }

    // The kind is the one no name ending is added for: ".partial" must stay the end of it.
    private fun create(name: String): Uri =
        DocumentsContract.createDocument(resolver, folder, "application/octet-stream", name) ?: throw IOException("could not create a file")

    private fun nameOf(file: Uri): String? = resolver.query(file, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

    /** Asked, not tried: a provider that can't would be left with a whole backup under the wrong name. */
    private fun canRename(file: Uri): Boolean = try {
        resolver.query(file, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use { it.moveToFirst() && it.getInt(0) and Document.FLAG_SUPPORTS_RENAME != 0 } ?: false
    } catch (_: Exception) {
        false
    }

    private fun delete(file: Uri) {
        try {
            DocumentsContract.deleteDocument(resolver, file)
        } catch (e: Exception) {
            Log.w(TAG, "a file in the backup folder could not be deleted: ${e.javaClass.simpleName}")
        }
    }

    /**
     * What is in the folder. A cloud folder that is still loading, or can't be reached, says so
     * only beside its list: that list is not the folder's, and nothing is deleted by it.
     */
    private fun list(): List<Pair<String, Uri>> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val cursor = resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME), null, null, null) ?: throw IOException("no list")
        return cursor.use { c ->
            val more = c.extras
            if (more?.getBoolean(DocumentsContract.EXTRA_LOADING, false) == true || more?.getString(DocumentsContract.EXTRA_ERROR) != null) throw IOException("only part of the list")
            buildList {
                while (c.moveToNext()) add((c.getString(1) ?: continue) to DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0) ?: continue))
            }
        }
    }

    /** Whatever the folder's provider throws (gone, not allowed any more, offline) is one thing here. */
    private fun reaching(block: () -> Unit) = try {
        block()
    } catch (e: BackupError) {
        throw e
    } catch (e: Exception) {
        throw BackupError(BackupProblem.Unreachable, e)
    }

    private companion object {
        const val TAG = "aeri"
    }
}
