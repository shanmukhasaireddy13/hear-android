package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.scrobble.ListenBrainz
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.openInBrowser
import io.github.grapedjuice.ytmrs.ui.tight
import io.github.grapedjuice.ytmrs.ui.uiFont

/** Settings › Last.fm and ListenBrainz. */
internal val connectionsSection = SettingsSection(
    page = SettingsPage.Connections,
    group = R.string.grp_connect,
    icon = Icons.Link,
    title = R.string.set_connections,
    detail = { stringResource(R.string.set_connections_detail) },
    words = "connections last.fm lastfm listenbrainz scrobble scrobbling token server connect",
) { ConnectionsPage(it) }

@Composable
private fun ConnectionsPage(model: AppModel) {
    val c = model.connections
    val context = LocalContext.current
    val state by c.state.collectAsState()
    val waiting by c.lastFmWaiting.collectAsState()
    val lastFmError by c.lastFmError.collectAsState()
    val busy by c.listenBrainzBusy.collectAsState()
    val lbError by c.listenBrainzError.collectAsState()
    Column {
        Group(stringResource(R.string.lastfm)) {
            val user = state.lastFmUser
            val detail = when {
                user != null -> stringResource(R.string.lastfm_connected, user)
                !state.lastFmAvailable -> stringResource(R.string.lastfm_unavailable)
                waiting -> stringResource(R.string.lastfm_allow)
                else -> stringResource(R.string.lastfm_detail)
            }
            Service(stringResource(R.string.lastfm), detail) {
                when {
                    user != null -> SheetButton(stringResource(R.string.disconnect), filled = false, enabled = true) { c.disconnectLastFm() }
                    !state.lastFmAvailable -> {}
                    waiting -> SheetButton(stringResource(R.string.cancel), filled = false, enabled = true) { c.cancelLastFm() }
                    else -> SheetButton(stringResource(R.string.connect), filled = true, enabled = true) { c.connectLastFm() }
                }
            }
            if (user == null && !waiting) lastFmError?.let { Trouble(it) }
        }
        Group(stringResource(R.string.listenbrainz)) {
            val user = state.listenBrainzUser
            val host = state.listenBrainzServer?.toUri()?.host
            val detail = when {
                user != null && host != null -> stringResource(R.string.listenbrainz_connected_server, user, host)
                user != null -> stringResource(R.string.listenbrainz_connected, user)
                else -> stringResource(R.string.listenbrainz_detail)
            }
            Service(stringResource(R.string.listenbrainz), detail) {
                if (user != null) SheetButton(stringResource(R.string.disconnect), filled = false, enabled = true) { c.disconnectListenBrainz() }
            }
            if (user == null) {
                Column(Modifier.aboveKeyboard()) {
                    Field(c.token, stringResource(R.string.user_token), stringResource(R.string.listenbrainz_token_hint), secret = true, last = false) {}
                    Field(c.server, stringResource(R.string.listenbrainz_server), stringResource(R.string.listenbrainz_server_hint), secret = false, last = true) {
                        if (c.token.text.isNotBlank()) c.connectListenBrainz()
                    }
                    lbError?.let { Trouble(it) }
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.End) {
                        SheetButton(stringResource(R.string.connect), filled = true, enabled = c.token.text.isNotBlank() && !busy) { c.connectListenBrainz() }
                    }
                }
                Divider()
                NavRow(Icons.Link, stringResource(R.string.listenbrainz_token_link), null, trailing = Icons.External) {
                    openInBrowser(context, ListenBrainz.SETTINGS_URL)
                }
            }
        }
        Note(stringResource(R.string.connections_note))
    }
}

/** What went wrong, under the service it is about. */
@Composable
private fun Trouble(text: String) {
    Text(
        text.replaceFirstChar { it.uppercase() }, color = Ytm.error, fontSize = 13.sp, lineHeight = 1.35.em,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
    )
}

/** A labeled one-line field: 48 high, round, on the overlay color. */
@Composable
private fun Field(state: TextFieldState, label: String, hint: String, secret: Boolean, last: Boolean, done: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) {
        Text(label, color = Ytm.dim, style = tight(12.5.sp, FontWeight.SemiBold), modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        Box(
            Modifier.fillMaxWidth().fieldBox(high = 48.dp, side = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (state.text.isEmpty()) Text(hint, color = Ytm.faint, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            val style = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = 14.5.sp)
            val field = Modifier.fillMaxWidth().semantics { contentDescription = label }
            if (secret) {
                // A token is as good as a password: dots, and nothing suggested or learned.
                BasicSecureTextField(
                    state = state,
                    textStyle = style,
                    cursorBrush = SolidColor(Ytm.accent),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = if (last) ImeAction.Done else ImeAction.Next),
                    onKeyboardAction = if (last) ({ done() }) else null,
                    modifier = field,
                )
            } else {
                BasicTextField(
                    state = state,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = style,
                    cursorBrush = SolidColor(Ytm.accent),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = if (last) ImeAction.Done else ImeAction.Next),
                    onKeyboardAction = if (last) ({ done() }) else null,
                    modifier = field,
                )
            }
        }
    }
}
