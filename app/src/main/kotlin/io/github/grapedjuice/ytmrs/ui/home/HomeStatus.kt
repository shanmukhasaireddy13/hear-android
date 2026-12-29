package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.EmptyPage
import io.github.grapedjuice.ytmrs.ui.Failed
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.skeletonItem

/** In the feed's place while it loads, when it could not, and when there is nothing in it. */
internal val statusSection = HomeSection { feed ->
    val model = feed.model
    val online by feed.online
    if (feed.layout?.empty == true) {
        item { EmptyPage(Icons.Home, stringResource(R.string.page_empty), stringResource(R.string.home_empty), action = stringResource(R.string.retry)) { model.loadHome() } }
    }
    when (val h = feed.home) {
        is Load.Loading -> skeletonItem { HomeSkeleton(chips = feed.chips.isEmpty(), feed.coming) }
        // Offline, the notice above says why: one message, and Try again under it.
        is Load.Failed -> item { Failed(if (online) h.message else null, onRetry = { model.loadHome() }) }
        is Load.Ready -> Unit
    }
}
