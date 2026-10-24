@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

/** Contract between the retention sheet/screen and its ViewModel: actions in, effects out. */
public typealias RetentionContract = (action: RetentionAction) -> Unit
