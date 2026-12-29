package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.AvatarButton
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.OfflineNotice
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.Tab
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.lookSpacing
import io.github.grapedjuice.ytmrs.ui.lookWeight
import java.util.Calendar

/** Time-based greeting header with compact HEAR eyebrow and account button. */
internal val headerSection = HomeSection { feed ->
    val model = feed.model
    item { Header(model) }
}

/** Replaced by the top-level pull-down Hear-offline animation banner. */
internal val offlineSection = HomeSection { _ -> }

@Composable
private fun Header(model: AppModel) {
    val ui = LocalUi.current
    val refresh = stringResource(R.string.home_refresh)
    val greeting = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            in 17..21 -> "Good evening"
            else -> "Late night listening"
        }
    }
    Row(
        Modifier
            .statusBarsPadding()
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(start = 18.dp, end = 10.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .semantics { customActions = listOf(CustomAccessibilityAction(refresh) { model.refreshHome() }) },
        ) {
            Text(
                text = "HEAR",
                color = Ytm.dim,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.14.em,
            )
            Text(
                text = greeting,
                color = Ytm.text,
                fontSize = 24.sp,
                fontWeight = lookWeight(FontWeight.ExtraBold),
                letterSpacing = lookSpacing((-0.03).em),
            )
        }
        AvatarButton(model) { ui.go(Route.Settings()) }
    }
}
