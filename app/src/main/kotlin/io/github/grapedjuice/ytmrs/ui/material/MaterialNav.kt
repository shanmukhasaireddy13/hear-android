package io.github.grapedjuice.ytmrs.ui.material

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.NavItem
import io.github.grapedjuice.ytmrs.ui.Tab
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.blockPointers
import io.github.grapedjuice.ytmrs.ui.dropShadow
import io.github.grapedjuice.ytmrs.ui.navItems
import io.github.grapedjuice.ytmrs.ui.tight
import io.github.grapedjuice.ytmrs.ui.tokenBackground

/**
 * The tabs in the Material You look: a bar as wide as the mini player and as tall as the design's
 * (56), each tab an icon with its name under it. The one shown stands on a tonal pill that grows
 * out of its middle.
 */
@Composable
internal fun MaterialNav(selected: Tab, modifier: Modifier, onSelect: (Tab) -> Unit) {
    val shape = Ytm.corners.bar(28)
    Row(
        modifier.fillMaxWidth().height(56.dp)
            .dropShadow(shape, Shadow(radius = 16.dp, spread = (-6).dp, color = Ytm.shadow(0.55f), offset = DpOffset(0.dp, 6.dp)))
            .blockPointers().clip(shape).tokenBackground(Ytm.theme) { it.navBg }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (item in navItems) NavTab(item, item.tab == selected) { onSelect(item.tab) }
    }
}

@Composable
private fun RowScope.NavTab(item: NavItem, on: Boolean, onClick: () -> Unit) {
    val motion = LocalMotion.current
    val shown by animateFloatAsState(if (on) 1f else 0f, motion.fadeTween(260), label = "tab")
    val text = stringResource(item.label)
    val press = remember { MutableInteractionSource() }
    val pill = Ytm.navSel
    // The bar stays as tall as it is, so its words grow with the text size only as far as there is room.
    val words = with(LocalDensity.current) { (12.dp * fontScale.coerceIn(0.9f, 1.15f)).toSp() }
    Column(
        Modifier.weight(1f).fillMaxHeight()
            .selectable(selected = on, interactionSource = press, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = text },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(width = 60.dp, height = 28.dp).clip(CircleShape)
                .drawBehind {
                    if (shown == 0f) return@drawBehind
                    val wide = size.width * (if (motion.still) 1f else 0.4f + 0.6f * shown)
                    drawRoundRect(pill, Offset((size.width - wide) / 2f, 0f), Size(wide, size.height), CornerRadius(size.height / 2f), alpha = shown)
                }
                .indication(press, LocalIndication.current),
            contentAlignment = Alignment.Center,
        ) {
            Icon(item.icon, contentDescription = null, tint = lerp(Ytm.navFgDim, Ytm.navSelFg, shown), modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text, color = lerp(Ytm.navFgDim, Ytm.text, shown), style = tight(words, if (on) FontWeight.Bold else FontWeight.Medium),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics {},
        )
    }
}
