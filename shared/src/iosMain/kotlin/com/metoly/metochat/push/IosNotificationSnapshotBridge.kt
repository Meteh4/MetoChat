@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

/** Swift-facing ABI. Keep this in :shared: core:data is an implementation dependency and its
 * public interfaces are not exported as Swift types by the Shared framework. */
public interface IosNotificationSnapshotBridge {
    public fun publishSnapshot(json: String): Boolean
    public fun forgetSnapshot(): Boolean
}
