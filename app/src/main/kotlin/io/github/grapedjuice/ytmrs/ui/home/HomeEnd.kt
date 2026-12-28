package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.CardBones
import io.github.grapedjuice.ytmrs.ui.Failed
import io.github.grapedjuice.ytmrs.ui.Skeleton
import io.github.grapedjuice.ytmrs.ui.TitleBone

/** Under the last shelf: the shape of the next one while it loads, or why it did not come. */
internal val endSection = HomeSection { feed ->
    val model = feed.model
    if (feed.layout == null) return@HomeSection
    when (feed.more) {
        HomeMore.Idle -> Unit
        HomeMore.Busy -> item(key = "end") {
            Skeleton {
                TitleBone(Modifier.padding(top = 24.dp, bottom = 10.dp))
                CardBones()
            }
        }
        HomeMore.Failed -> item(key = "end failed") { Failed(R.string.error_generic, onRetry = model::moreHome) }
    }
}
