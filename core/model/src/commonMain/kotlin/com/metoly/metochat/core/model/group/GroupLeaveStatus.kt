package com.metoly.metochat.core.model.group

import kotlinx.serialization.Serializable

/** Authenticated server membership status, never permission to send MLS application content.
 * [Left] means this account's participant row was removed by its own exit or an earlier peer
 * mutation. Retained installations complete the signed MLS Remove Commit asynchronously; their
 * old-epoch sends remain blocked until activation. [Pending] never counts as an exit. */
@Serializable
public enum class GroupLeaveStatus { NotRequested, Pending, Left }
