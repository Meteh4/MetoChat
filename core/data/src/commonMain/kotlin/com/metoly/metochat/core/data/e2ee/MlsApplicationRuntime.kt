@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/** The timeline, read receipts and chat-list catch-up MUST use one native MLS application
 * receiver, lock and ratchet. Null is a missing platform provider, never legacy permission. */
internal class MlsApplicationRuntime(val messages: MlsApplicationMessages?)
