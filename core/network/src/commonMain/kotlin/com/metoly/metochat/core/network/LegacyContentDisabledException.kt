@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network

/**
 * The first-release client has no legacy content transport. Historical data can still be read
 * or erased, but a stale composer/caller must not send text, a title, URL, poll or raw media to
 * a pre-cutover server. Keep this guard in the real transport as well as at the repository and
 * database boundaries; fakes used by historical unit tests are not the production transport.
 */
public class LegacyContentDisabledException : IllegalStateException("Legacy content transport is disabled; use MLS")
