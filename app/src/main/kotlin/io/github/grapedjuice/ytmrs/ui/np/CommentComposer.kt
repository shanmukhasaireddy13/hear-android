package io.github.grapedjuice.ytmrs.ui.np

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AccountState
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Avatar
import io.github.grapedjuice.ytmrs.ui.BusyRing
import io.github.grapedjuice.ytmrs.ui.IconButton
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.icon
import io.github.grapedjuice.ytmrs.ui.sheetField
import io.github.grapedjuice.ytmrs.ui.tight
import io.github.grapedjuice.ytmrs.ui.toastTimeoutMs
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.delay

private val SendIcon = icon("comment_send", "M12 19V5", "M5 12l7-7 7 7")

/** The lines the field grows to before it scrolls. */
private const val FIELD_LINES = 5

/**
 * The bottom of the comments, over the keyboard or the gesture bar: the field [draft] is written
 * in, a way to sign in ([onSignIn]) signed out, or a word that nothing can be written here, when
 * YouTube gave the account no way to. With [asked] the field takes the keyboard, once: [onAsked]
 * says that it did.
 */
@Composable
internal fun CommentComposer(model: AppModel, account: AccountState, draft: CommentDraft, s: CommentsState, asked: Boolean, onAsked: () -> Unit, onSignIn: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ytm.line))
        Column(Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)).padding(bottom = 8.dp)) {
            CommentNote(draft)
            when (account) {
                AccountState.Loading -> Unit
                AccountState.SignedOut -> Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onSignIn).heightIn(min = 48.dp).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.LogIn, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.comments_sign_in), color = Ytm.dim, style = tight(14.5.sp, FontWeight.SemiBold))
                }
                is AccountState.SignedIn -> {
                    if (s.refused) Again(s.renewing, s::again)
                    if (s.cant && draft.replyTo == null) {
                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
                            Text(stringResource(R.string.comments_cant), color = Ytm.dim, fontSize = 14.5.sp)
                        }
                    } else {
                        draft.replyTo?.let { ReplyLine(it, onCancel = draft::leaveReply) }
                        Field(model, account, draft, s, asked, onAsked)
                    }
                }
            }
        }
    }
    // The keyboard takes Back first by itself; then the reply goes, and after that the sheet.
    BackHandler(enabled = draft.replyTo != null && !draft.sending, onBack = draft::leaveReply)
}

/** How the last one went, or what else there is to say here. */
@Composable
internal fun CommentNote(draft: CommentDraft) {
    val note = draft.note ?: return
    val context = LocalContext.current
    LaunchedEffect(note) {
        if (!note.brief) return@LaunchedEffect
        delay(toastTimeoutMs(context, hasAction = false))
        draft.forget(note)
    }
    Text(
        note.words ?: stringResource(note.id), color = if (note.bad) Ytm.error else Ytm.dim, fontSize = 13.sp, lineHeight = 1.35.em, maxLines = 4, overflow = TextOverflow.Ellipsis,
        style = ownDirection(LocalTextStyle.current), modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Comments came signed out, so nothing can be done with them: one line that asks for them as the account again. */
@Composable
private fun Again(busy: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = !busy, role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.comments_again), color = Ytm.dim, fontSize = 13.sp, lineHeight = 1.35.em, modifier = Modifier.weight(1f))
        if (busy) {
            Spacer(Modifier.width(10.dp))
            BusyRing(Ytm.dim)
        }
    }
}

/** [style] for what people wrote: it reads the way its own words do, whichever way the phone's language does. */
internal fun ownDirection(style: TextStyle): TextStyle = style.copy(textDirection = TextDirection.Content)

/** Who is being answered, and a cross to write a new comment instead. */
@Composable
private fun ReplyLine(to: ReplyTo, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.comments_replying_to, to.author), color = Ytm.dim, style = ownDirection(tight(13.sp, FontWeight.Medium)), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(Icons.Close, stringResource(R.string.comments_reply_cancel), onCancel, size = 32.dp, iconSize = 16.dp)
    }
}

@Composable
private fun Field(model: AppModel, account: AccountState.SignedIn, draft: CommentDraft, s: CommentsState, asked: Boolean, onAsked: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(asked) {
        if (!asked) return@LaunchedEffect
        focus.requestFocus()
        // Back may have put it away with the cursor still in the field.
        keyboard?.show()
        onAsked()
    }
    val reply = draft.replyTo != null
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.Bottom) {
        if (account.info?.photo != null) {
            Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) { Avatar(model, 32.dp) }
            Spacer(Modifier.width(10.dp))
        }
        val shown = draft.shown
        // The cursor is the field's own; a text that comes from elsewhere has it at its end.
        var typed by remember(draft, draft.replyTo?.id) { mutableStateOf(TextFieldValue(shown, TextRange(shown.length))) }
        val value = if (typed.text == shown) typed else TextFieldValue(shown, TextRange(shown.length))
        var typing by remember { mutableStateOf(false) }
        val hint = stringResource(if (reply) R.string.comments_add_reply else R.string.comments_add)
        BasicTextField(
            value = value,
            onValueChange = {
                typed = it
                draft.write(it.text)
            },
            maxLines = FIELD_LINES,
            textStyle = TextStyle(fontFamily = uiFont, color = if (draft.sending) Ytm.dim else Ytm.text, fontSize = 15.sp, lineHeight = 1.35.em, textDirection = TextDirection.Content),
            cursorBrush = SolidColor(Ytm.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            // The hint is drawn, not part of the field: TalkBack hears it this way.
            modifier = Modifier.weight(1f).focusRequester(focus).onFocusChanged { typing = it.isFocused }.semantics { contentDescription = hint },
        ) { inner ->
            Box(
                Modifier.fillMaxWidth().sheetField(Ytm.corners.button(24), high = 48.dp, side = 16.dp, up = 10.dp, typing = typing),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (shown.isEmpty()) Text(hint, color = Ytm.dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                inner()
            }
        }
        val label = stringResource(if (reply) R.string.comments_send_reply else R.string.comments_send)
        val on = draft.ready && (reply || s.create != null)
        Box(
            Modifier.padding(start = 4.dp).size(48.dp).clip(CircleShape).clickable(enabled = on, role = Role.Button) { draft.send(s.create, s.who) }.semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(if (on) Ytm.accent else Ytm.surface2), contentAlignment = Alignment.Center) {
                if (draft.sending) BusyRing(Ytm.dim) else Icon(SendIcon, contentDescription = null, tint = if (on) Ytm.onAccent else Ytm.faint, modifier = Modifier.size(19.dp))
            }
        }
    }
}
