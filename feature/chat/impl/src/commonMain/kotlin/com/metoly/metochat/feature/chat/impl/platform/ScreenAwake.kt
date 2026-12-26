@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.Composable

/** Keeps the screen awake only while this composition owns an active playback lease. */
@Composable
internal expect fun KeepScreenAwake(active: Boolean)

/** Main-thread lease accounting for a shared platform flag. */
internal class ScreenAwakeLeases(
    private val read: () -> Boolean,
    private val write: (Boolean) -> Unit,
) {
    private val owners = mutableSetOf<Any>()
    private var previous = false

    val isEmpty: Boolean get() = owners.isEmpty()

    fun acquire(owner: Any) {
        if (!owners.add(owner)) return
        if (owners.size == 1) {
            previous = read()
            write(true)
        }
    }

    fun release(owner: Any) {
        if (owners.remove(owner) && owners.isEmpty()) write(previous)
    }
}
