package io.github.grapedjuice.ytmrs.ui.settings

import android.accounts.AccountManager
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.SignInActivity
import io.github.grapedjuice.ytmrs.SignInSite
import io.github.grapedjuice.ytmrs.ui.AccountState
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Avatar
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LineBones
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.PanelBones
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.Skeleton
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.tight

/** Settings › Account: opened from the card at the top of Settings, or from its row when a search matches its words. */
internal val accountSection = SettingsSection(
    page = SettingsPage.Account,
    group = null,
    icon = Icons.User,
    title = R.string.set_account,
    detail = { stringResource(R.string.set_account_detail) },
    words = "account sign in out google channel",
) { AccountPage(it) }

@Composable
private fun AccountPage(model: AppModel) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val state by model.account.state.collectAsState()
    val busy by model.account.busy.collectAsState()
    when (val s = state) {
        AccountState.Loading -> Skeleton {
            PanelBones { LineBones(1, Modifier.padding(vertical = 6.dp)) }
            PanelBones(titled = true) { repeat(2) { i -> LineBones(i + 2, Modifier.padding(vertical = 8.dp)) } }
        }
        AccountState.SignedOut -> Column {
            Group(stringResource(R.string.grp_google)) {
                Opt(stringResource(R.string.sign_in), stringResource(R.string.sign_in_explain)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SheetButton(stringResource(R.string.sign_in_with_google), filled = true, enabled = !busy) {
                            context.startActivity(Intent(context, SignInActivity::class.java))
                        }
                    }
                }
                PhoneAccount(enabled = !busy)
            }
            Note(stringResource(R.string.sign_in_privacy))
        }
        is AccountState.SignedIn -> Column {
            AccountCard(model) {}
            if (s.channels.size > 1) {
                Group(stringResource(R.string.grp_channels)) {
                    s.channels.forEachIndexed { i, ch ->
                        if (i > 0) Divider()
                        val on = ch.pageId == s.pageId
                        Radio(ch.name, ch.handle, on, enabled = !busy) { model.account.switchChannel(ch.pageId) }
                    }
                }
            }
            Group(stringResource(R.string.grp_google)) {
                NavRow(Icons.LogOut, stringResource(R.string.sign_out), stringResource(R.string.sign_out_detail), chevron = false) {
                    model.account.signOut()
                    ui.toast(ui.string(R.string.toast_signed_out))
                }
            }
            Note(stringResource(R.string.premium_note))
        }
    }
}

/**
 * Picks one of the Google accounts on this phone, in Android's own list, and opens Google's page
 * with its address filled in. Only the address is told: Google gives a session to its own apps
 * alone, so its page still asks for the password, or another proof. Not there on a phone without
 * Google's accounts, where that list would be empty.
 */
@Composable
private fun PhoneAccount(enabled: Boolean) {
    val context = LocalContext.current
    if (!remember { hasGoogleAccounts(context) }) return
    val picked = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val email = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        if (result.resultCode == Activity.RESULT_OK && email != null) context.startActivity(SignInActivity.intent(context, SignInSite.YouTube, email))
    }
    Divider()
    NavRow(Icons.User, stringResource(R.string.sign_in_phone_account), stringResource(R.string.sign_in_phone_account_detail)) {
        if (!enabled) return@NavRow
        try {
            picked.launch(AccountManager.newChooseAccountIntent(null, null, arrayOf(GOOGLE), null, null, null, null))
        } catch (_: ActivityNotFoundException) {
            context.startActivity(SignInActivity.intent(context, SignInSite.YouTube))
        }
    }
}

/** The type of Google's accounts. */
private const val GOOGLE = "com.google"

/** Whether this phone can hold Google accounts, with or without one on it. */
private fun hasGoogleAccounts(context: Context): Boolean = AccountManager.get(context).authenticatorTypes.any { it.type == GOOGLE }

/** The account card at the top of Settings: avatar, name, and how it is signed in. */
@Composable
internal fun AccountCard(model: AppModel, onClick: () -> Unit) {
    val state by model.account.state.collectAsState()
    val s = state as? AccountState.SignedIn
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 20.dp).fillMaxWidth().clip(Ytm.corners.panel(24))
            // Material's cards are of one color.
            .background(Brush.linearGradient(listOf(Ytm.accentSoft, if (LocalSpec.current.style == LookStyle.Material) Ytm.accentSoft else Ytm.surface))).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(model, 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            val name = when {
                s != null -> s.info?.name ?: stringResource(R.string.signed_in)
                else -> stringResource(R.string.not_signed_in)
            }
            Text(name, color = Ytm.text, style = tight(16.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (s != null) s.info?.handle ?: stringResource(R.string.signed_in) else stringResource(R.string.sign_in_pitch),
                color = Ytm.dim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.ChevronRight, contentDescription = null, tint = Ytm.faint, modifier = Modifier.size(20.dp))
    }
}
