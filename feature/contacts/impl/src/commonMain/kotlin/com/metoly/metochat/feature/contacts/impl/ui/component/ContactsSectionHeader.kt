@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption

/**
 * The quiet caption over a group of tiles, as on the profile tab and in the group sheets, with an
 * optional count in a pill at the end (how many friends match, how many requests wait). A `null`
 * [count] shows no pill — while the number is not known yet, say.
 */
@Composable
internal fun ContactsSectionHeader(title: String, modifier: Modifier = Modifier, count: Int? = null) {
    MetoSectionCaption(title = title, modifier = modifier, badge = count?.toString())
}
