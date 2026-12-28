package io.github.grapedjuice.ytmrs.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.runtime.snapshotFlow
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.UploadProblem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What Android's file picker shows for songs to upload. */
internal val SONG_FILES = arrayOf("audio/*", "application/ogg")

/** Picks songs to upload with [open], Android's file picker, or says why that can't be done now. */
internal fun Ui.pickUploads(open: () -> Unit) {
    when {
        !library.signedIn -> toast(string(R.string.upload_error_signed_out))
        !library.uploader.canUpload -> toast(string(R.string.upload_error_not_allowed))
        !offline.online.value -> toast(string(R.string.error_offline))
        else -> try {
            open()
        } catch (_: ActivityNotFoundException) {
            toast(string(R.string.backup_no_picker))
        }
    }
}

/** Uploads the songs behind [uris]. On mobile data with Wi-Fi only on it asks first. */
internal fun Ui.upload(uris: List<Uri>) {
    if (uris.isEmpty()) return
    val uploader = library.uploader
    scope.launch {
        val picked = uploader.look(uris)
        if (picked.isEmpty()) return@launch
        val fit = picked.filter { it.problem == null }
        fun go() {
            uploader.add(picked)
            // Those that can't be uploaded have a row that says why.
            if (fit.isNotEmpty()) toast(plural(R.plurals.toast_uploading, fit.size, fit.size))
        }
        if (fit.isEmpty() || !uploader.asksFirst) {
            go()
            return@launch
        }
        val size = Formatter.formatShortFileSize(context, fit.sumOf { it.size })
        var yes = false
        val question = ConfirmAsk(string(R.string.upload_metered_title), plural(R.plurals.upload_metered_body, fit.size, fit.size, size), string(R.string.upload_short)) {
            yes = true
            go()
        }
        ask(question)
        // Closing the sheet is a no too, and nothing else tells of it.
        snapshotFlow { confirm === question && (sheet == Sheet.Confirm || over == Sheet.Confirm) }.first { up -> !up }
        if (!yes) uploader.drop(picked)
    }
}

/** What to say about [problem]. */
@StringRes
internal fun uploadWords(problem: UploadProblem): Int = when (problem) {
    UploadProblem.SignedOut -> R.string.upload_error_signed_out
    UploadProblem.OtherAccount -> R.string.upload_error_other_account
    UploadProblem.AlreadyThere -> R.string.upload_error_already_there
    UploadProblem.WrongType -> R.string.upload_error_type
    UploadProblem.TooLarge -> R.string.upload_error_too_large
    UploadProblem.Unreadable -> R.string.upload_error_unreadable
    UploadProblem.Offline -> R.string.upload_error_offline
    UploadProblem.NotAllowed -> R.string.upload_error_not_allowed
    UploadProblem.Refused -> R.string.upload_error_refused
    UploadProblem.TimeLimit -> R.string.upload_error_time_limit
}

/** Whether another try can end better, with the same file and the same account. */
internal fun canRetry(problem: UploadProblem): Boolean = when (problem) {
    UploadProblem.Offline, UploadProblem.Refused, UploadProblem.Unreadable, UploadProblem.TimeLimit, UploadProblem.SignedOut -> true
    UploadProblem.OtherAccount, UploadProblem.AlreadyThere, UploadProblem.WrongType, UploadProblem.TooLarge, UploadProblem.NotAllowed -> false
}
