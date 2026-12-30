package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.UploadItem
import io.github.grapedjuice.ytmrs.player.UploadList
import io.github.grapedjuice.ytmrs.player.UploadState

/** How many of the songs on their way have a row of their own. */
private const val SHOWN = 5

/** What the Uploads chip has above its songs. It stays the same while only the progress moves. */
internal data class UploadRows(val busy: Boolean, val failed: List<UploadItem>, val arriving: Int, val deletion: Deletion?) {
    constructor(list: UploadList, arrivals: Arrivals, deletion: Deletion? = null) : this(list.busy, list.failed, if (list.busy) 0 else arrivals.shown, deletion)

    private val heading: Boolean get() = failed.size > 1

    /** How many items of the list they take. */
    val size: Int get() = (if (deletion != null) 1 else 0) + (if (busy) 1 else 0) + (if (heading) 1 else 0) + failed.size + (if (arriving > 0) 1 else 0)

    /** Puts them in the list: what is being deleted, what is on its way ([uploads]), what failed, and what is yet to show up. */
    fun addTo(scope: LazyListScope, lib: LibraryModel, uploads: State<UploadList>) {
        if (deletion != null) scope.item(key = "up-gone") { DeletingCard(deletion) { lib.stopDeleting() } }
        if (busy) scope.item(key = "up-now") { UploadingCard(uploads, { lib.uploader.cancel(it) }, { lib.uploader.cancelAll() }) }
        if (heading) scope.item(key = "up-failed") { FailedHead { lib.uploader.clearFailed() } }
        scope.items(failed, key = { "up-f-" + it.id }) { FailedRow(it, { lib.uploader.retry(it.id) }, { lib.uploader.dismiss(it.id) }) }
        if (arriving > 0) scope.item(key = "up-new") { ArrivingNote(arriving, { lib.loadUploads(again = true) }, { lib.hideArrivals() }) }
    }
}

private fun Modifier.card(): Modifier = padding(start = 16.dp, end = 16.dp, bottom = 10.dp).fillMaxWidth()

@Composable
internal fun DeletingCard(deletion: Deletion, onStop: () -> Unit) {
    val done by deletion.done.collectAsState()
    Column(Modifier.card().clip(Ytm.corners.panel(16)).background(Ytm.surface).padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 14.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.deleting_of, (done + 1).coerceAtMost(deletion.total), deletion.total),
                color = Ytm.text, style = tight(15.sp, lookWeight(FontWeight.Bold)), modifier = Modifier.weight(1f).semantics { heading() },
            )
            Spacer(Modifier.width(8.dp))
            PillButton(stringResource(R.string.delete_stop), onStop)
        }
        ProgressLine(done.toFloat() / deletion.total, stringResource(R.string.delete_progress), Modifier.padding(end = 4.dp))
    }
}

/** How far something is, from 0 to 1; [label] says what to who only hears it. */
@Composable
private fun ProgressLine(done: Float, label: String, modifier: Modifier = Modifier) {
    Box(
        modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Ytm.surface2)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(done, 0f..1f)
            },
    ) {
        Box(Modifier.fillMaxWidth(done).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Ytm.accent))
    }
}

@Composable
internal fun UploadingCard(uploads: State<UploadList>, onCancel: (Long) -> Unit, onCancelAll: () -> Unit) {
    val list by uploads
    val active = list.active
    Column(Modifier.card().clip(Ytm.corners.panel(16)).background(Ytm.surface).padding(top = 8.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 14.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (list.total > 1) stringResource(R.string.uploading_of, list.place, list.total) else pluralString(R.plurals.toast_uploading, 1, 1),
                color = Ytm.text, style = tight(15.sp, lookWeight(FontWeight.Bold)), modifier = Modifier.weight(1f).semantics { heading() },
            )
            Spacer(Modifier.width(8.dp))
            PillButton(stringResource(R.string.upload_cancel_all), onCancelAll)
        }
        for (item in active.take(SHOWN)) key(item.id) { SendingRow(item) { onCancel(item.id) } }
        val more = active.size - SHOWN
        if (more > 0) {
            Text(pluralString(R.plurals.uploads_more, more, more), color = Ytm.dim, fontSize = 13.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 6.dp))
        }
    }
}

/** A song being sent, with how far it is, or one that waits. */
@Composable
private fun SendingRow(item: UploadItem, onCancel: () -> Unit) {
    val done = (item.state as? UploadState.Sending)?.fraction
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.name, color = if (done != null) Ytm.text else Ytm.dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = tight(14.sp, FontWeight.Medium), modifier = Modifier.weight(1f),
                )
                if (done != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.percent, (done * 100).toInt()), color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1)
                }
            }
            if (done != null) ProgressLine(done, stringResource(R.string.upload_progress))
        }
        IconButton(Icons.Close, stringResource(R.string.upload_cancel_song, item.name), onCancel, size = 40.dp, iconSize = 18.dp)
    }
}

@Composable
internal fun FailedHead(onClear: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.uploads_failed), color = Ytm.text, style = tight(15.sp, lookWeight(FontWeight.Bold)), modifier = Modifier.weight(1f).semantics { heading() })
        Spacer(Modifier.width(8.dp))
        PillButton(stringResource(R.string.clear), onClear)
    }
}

/** A song that couldn't be uploaded, and why. */
@Composable
internal fun FailedRow(item: UploadItem, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val problem = item.problem ?: return
    Row(
        Modifier.card().clip(Ytm.corners.panel(16)).background(Ytm.surface).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.name, color = Ytm.text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = tight(14.sp, FontWeight.Medium))
            Text(stringResource(uploadWords(problem)), color = Ytm.error, fontSize = 13.sp, lineHeight = 1.35.em, modifier = Modifier.padding(top = 2.dp))
        }
        if (canRetry(problem)) {
            Spacer(Modifier.width(8.dp))
            // Which song it is for, to who only hears it.
            val said = stringResource(R.string.upload_retry_song, item.name)
            PillButton(stringResource(R.string.retry), onRetry, modifier = Modifier.semantics { contentDescription = said; role = Role.Button })
        }
        Spacer(Modifier.width(4.dp))
        IconButton(Icons.Close, stringResource(R.string.upload_dismiss_song, item.name), onDismiss, size = 40.dp, iconSize = 18.dp)
    }
}

/** [count] songs are uploaded, but not in the list yet. */
@Composable
internal fun ArrivingNote(count: Int, onCheckAgain: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.card().clip(Ytm.corners.panel(16)).background(Ytm.surface).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).padding(top = 6.dp)) {
            Text(pluralString(R.plurals.uploads_arriving, count, count), color = Ytm.text, fontSize = 13.5.sp, lineHeight = 1.4.em)
            Spacer(Modifier.height(10.dp))
            PillButton(stringResource(R.string.check_again), onCheckAgain)
        }
        Spacer(Modifier.width(4.dp))
        IconButton(Icons.Close, stringResource(R.string.upload_dismiss_note), onDismiss, size = 40.dp, iconSize = 18.dp)
    }
}
