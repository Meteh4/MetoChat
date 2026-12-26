@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.auth

import kotlinx.serialization.Serializable

/** Third-party identity providers supported by MetoChat. */
@Serializable
public enum class SocialProvider {
    Google,
    Apple,
}
