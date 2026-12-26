@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.common.http

/**
 * How the app identifies itself to third-party services. OpenStreetMap's tile and Nominatim usage
 * policies require a User-Agent that names the application and a way to contact it; generic
 * library User-Agents get blocked.
 */
public object AppHttpIdentity {
    public const val WEBSITE: String = "https://github.com/Meteh4/MetoChat"
    public const val USER_AGENT: String = "MetoChat/1.0 (+$WEBSITE)"
}
