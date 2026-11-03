package com.metoly.metochat.core.model.group

import kotlinx.serialization.Serializable

/** Server-observed status, not permission to send MLS application content. A request or SQL
 * participant deletion alone is not completion; [Left] requires successor Commit activation. */
@Serializable
public enum class GroupLeaveStatus { NotRequested, Pending, Left }
