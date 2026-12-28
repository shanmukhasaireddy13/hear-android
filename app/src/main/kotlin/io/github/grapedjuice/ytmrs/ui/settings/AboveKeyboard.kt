package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity

/**
 * While a field in this is typed in, the page scrolls so that all of it stands above the keyboard: the
 * field, its button and what is said under them, not only the line that is typed. The page's list has to
 * end at the keyboard (imePadding).
 */
@Composable
internal fun Modifier.aboveKeyboard(): Modifier {
    val bring = remember { BringIntoViewRequester() }
    var typing by remember { mutableStateOf(false) }
    var tall by remember { mutableIntStateOf(0) }
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(typing, keyboard, density) {
        // Again as the keyboard comes up, and when something is said under the field.
        if (typing) snapshotFlow { keyboard.getBottom(density) to tall }.collect { bring.bringIntoView() }
    }
    return this.bringIntoViewRequester(bring).onFocusChanged { typing = it.hasFocus }.onSizeChanged { tall = it.height }
}
