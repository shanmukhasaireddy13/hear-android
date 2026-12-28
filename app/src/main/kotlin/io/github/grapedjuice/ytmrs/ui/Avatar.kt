package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import coil3.compose.AsyncImage
import io.github.grapedjuice.ytmrs.R

/** The account's photo, or its initial (a person signed out) on the accent's gradient. */
@Composable
fun Avatar(model: AppModel, size: Dp) {
    val state by model.account.state.collectAsState()
    val s = state as? AccountState.SignedIn
    val photo = s?.info?.photo
    val accent = Ytm.accent
    val acc2 = remember(accent) { shiftHue(accent, 40f) }
    Box(Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(accent, acc2))), contentAlignment = Alignment.Center) {
        val initial = s?.info?.name?.trim()?.firstOrNull()?.uppercase()
        if (initial != null) {
            Text(initial, color = Ytm.onAccent, style = tight((size.value * 0.39f).sp, FontWeight.ExtraBold))
        } else {
            Icon(Icons.User, contentDescription = null, tint = Ytm.onAccent, modifier = Modifier.size(size * 0.5f))
        }
        if (photo != null) RetryImage { failed -> AsyncImage(photo, contentDescription = null, contentScale = ContentScale.Crop, onError = { failed() }, modifier = Modifier.size(size).clip(CircleShape)) }
    }
}

/** Home's avatar button: 36, opens Settings. */
@Composable
fun AvatarButton(model: AppModel, onClick: () -> Unit) {
    val label = stringResource(R.string.settings)
    // Drawn 44, tapped in 48 ([minTouchTarget]); the press shows on the drawn circle only.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(44.dp).minTouchTarget()
            .clickable(interactionSource = press, indication = null, onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).indication(press, LocalIndication.current), contentAlignment = Alignment.Center) {
            Avatar(model, 36.dp)
        }
    }
}

/** [c] with its hue turned by [degrees] (the avatar's second gradient color). */
private fun shiftHue(c: Color, degrees: Float): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(android.graphics.Color.argb((c.alpha * 255).toInt(), (c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), hsl)
    hsl[0] = (hsl[0] + degrees) % 360f
    return Color(ColorUtils.HSLToColor(hsl))
}
