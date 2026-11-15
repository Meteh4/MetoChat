@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

/**
 * Custom SQLSTATE codes raised by the database RPCs.
 * Source of truth: `supabase/migrations/20261008120000_social_graph_and_conversations.sql` (MC001–MC006,
 * MC401), `supabase/migrations/20261008200000_messaging.sql` (MC007, MC008),
 * `supabase/migrations/20261009120000_media_messages.sql` (MC009),
 * `supabase/migrations/20261011120000_message_actions.sql` (MC010, MC011), and
 * `supabase/migrations/20261015120400_group_conversations.sql` (MC012–MC016),
 * `supabase/migrations/20261025120000_user_relationships.sql` (MC017), and
 * `supabase/migrations/20261016120000_notifications.sql` (MC020).
 * `supabase/migrations/20261101120000_device_sessions.sql` (MC028, MC029).
 * `supabase/migrations/20261111120000_e2ee_messaging.sql`,
 * `supabase/migrations/20261113120000_e2ee_key_exchange.sql`, and
 * `supabase/migrations/20261118120000_e2ee_device_link.sql` use their own `EE…` prefix
 * (`E2EE_*` below); `RemoteFailure` accepts both as domain refusals.
 */
internal object RemoteErrorCodes {
    const val USER_NOT_FOUND: String = "MC001"
    const val CANNOT_ADD_SELF: String = "MC002"
    const val ALREADY_FRIENDS: String = "MC003"
    const val REQUEST_ALREADY_SENT: String = "MC004"
    const val REQUEST_NOT_FOUND: String = "MC005"
    const val NOT_FRIENDS: String = "MC006"
    const val CONVERSATION_NOT_FOUND: String = "MC007"
    const val INVALID_MESSAGE: String = "MC008"

    /** `send_message`: an attachment path has no uploaded file (upload again, then retry). */
    const val ATTACHMENT_MISSING: String = "MC009"

    /** Edit / delete / react refused: not the sender, too late, or the message was deleted. */
    const val MESSAGE_ACTION_NOT_ALLOWED: String = "MC010"

    /** The message does not exist in a conversation of the user. */
    const val MESSAGE_NOT_FOUND: String = "MC011"

    const val GROUP_INVALID_TITLE: String = "MC012"
    const val GROUP_PERMISSION_DENIED: String = "MC013"
    const val GROUP_LAST_ADMINISTRATOR: String = "MC014"
    const val GROUP_TOO_MANY_MEMBERS: String = "MC015"
    const val GROUP_MEMBER_REQUIRED: String = "MC016"

    /** One of the two users has blocked the other: no message, request or direct chat passes (ADR 0029). */
    const val USER_BLOCKED: String = "MC017"

    /** `register_device_token`: the platform or the push target is not usable. */
    const val INVALID_DEVICE_TOKEN: String = "MC020"

    /** `delete_account`: entered email does not match the signed-in account's email (ADR 0036). */
    const val ACCOUNT_DELETION_EMAIL_MISMATCH: String = "MC022"

    /** `delete_account`: reauthentication OTP code is missing, wrong, or expired (ADR 0036). */
    const val ACCOUNT_DELETION_INVALID_CODE: String = "MC023"

    /** `request_data_export`: user already requested an export within the last 24 hours (ADR 0037). */
    const val DSAR_EXPORT_RATE_LIMITED: String = "MC024"

    /** `request_data_export`: an export job is already pending or processing (ADR 0037). */
    const val DSAR_EXPORT_IN_PROGRESS: String = "MC025"

    /** DSAR export archive is not ready or has expired (ADR 0037). */
    const val DSAR_EXPORT_NOT_READY: String = "MC026"

    /** `request_data_export`: delivery method is not `in_app` or `email` (ADR 0037). */
    const val DSAR_EXPORT_INVALID_DELIVERY_METHOD: String = "MC027"

    /** The GoTrue session of this device no longer exists: it was signed out elsewhere (ADR 0038). */
    const val DEVICE_SESSION_ENDED: String = "MC028"

    /** The device session to revoke is not a live session of the caller (ADR 0038). */
    const val DEVICE_SESSION_NOT_FOUND: String = "MC029"

    /** `set_presence_visibility`: visibility is not `everyone`, `friends`, or `nobody` (ADR 0039). */
    const val INVALID_PRESENCE_VISIBILITY: String = "MC030"

    /** `retention_run`: pg_cron not installed / retention job not available. */
    const val RETENTION_NOT_AVAILABLE: String = "MC031"

    /**
     * P06-010: the attachment commit boundary refused the message. One code for every reason:
     * the object is unregistered, already on a deletion path, never confirmed as uploaded, or the
     * reference that published it is missing. The user obligation is the same in all of them —
     * nothing was sent — and the reason stays in the message text, never in a second code.
     *
     * Deployed in `20270118123200_attachment_guard_error_codes.sql` and `20270118123500_held_path_error_code.sql`.
     * Measured reachability: `docs/qa/p06-010-guard-raise-matrix.md`.
     */
    const val ATTACHMENT_NOT_COMMITTABLE: String = "MC032"

    const val NOT_AUTHENTICATED: String = "MC401"

    // E2EE (ADR 0048). Raised by the encrypted-message and key-directory RPCs.

    /** `send_encrypted_message`: the conversation is not the caller's (EE007). */
    const val E2EE_CONVERSATION_NOT_FOUND: String = "EE007"

    /** `send_encrypted_message`: empty or oversized ciphertext / nonce / sender key id (EE008). */
    const val E2EE_INVALID_MESSAGE: String = "EE008"

    /** `publish_device_key` / `get_peer_device_key`: an unusable key or device id (EE009). */
    const val E2EE_INVALID_DEVICE_KEY: String = "EE009"

    /** `save_key_backup`: an empty or oversized backup bundle (EE010). */
    const val E2EE_INVALID_KEY_BACKUP: String = "EE010"

    /** Device-link request is malformed or its one-time token does not match (EE011). */
    const val E2EE_INVALID_DEVICE_LINK: String = "EE011"

    /** Device-link request expired before it was approved/consumed (EE012). */
    const val E2EE_DEVICE_LINK_EXPIRED: String = "EE012"

    /** Device-link request has already been completed or consumed (EE013). */
    const val E2EE_DEVICE_LINK_CONSUMED: String = "EE013"

    /** Group-key publication must refresh membership and regenerate keys (EG011). */
    const val GROUP_E2EE_STALE_EPOCH: String = "EG011"

    /** This sender/epoch already has an immutable, different key batch (EG012). */
    const val GROUP_E2EE_ALREADY_PUBLISHED: String = "EG012"

    /** A group accepts only signed, epoch-bound ciphertext; the plaintext path was used (EG013). */
    const val GROUP_E2EE_ENCRYPTION_REQUIRED: String = "EG013"

    /** The group has not been switched to encrypted messaging yet (EG014). */
    const val GROUP_E2EE_UNAVAILABLE: String = "EG014"

    /** Malformed group ciphertext, signature or epoch; a retry asked for a different row (EG015). */
    const val GROUP_E2EE_INVALID_MESSAGE: String = "EG015"

    /** The sender has no complete key batch for this epoch (EG016). */
    const val GROUP_E2EE_KEY_NOT_PUBLISHED: String = "EG016"

    /** A group E2EE RPC was called without a session (EG401). */
    const val GROUP_E2EE_NOT_AUTHENTICATED: String = "EG401"

    /** An E2EE RPC was called without a session (EE401). */
    const val E2EE_NOT_AUTHENTICATED: String = "EE401"

    /** P03-043: the canonical MLS client ID already names different opaque bytes. */
    const val MLS_MESSAGE_CONFLICT: String = "EM027"

    // P02 device directory (`20270118123800`/`20270118123900`). EE010…EE013 are the legacy
    // key-backup and device-link codes, so these start at EE015; nothing here reuses a number a
    // shipped client already maps.

    /** `request_mls_device_challenge`: the device id is not a canonical lowercase UUID v4 (EE015). */
    const val MLS_DEVICE_ID_INVALID: String = "EE015"

    /** `register_mls_device`: no challenge was issued for this account, device and value (EE016). */
    const val MLS_CHALLENGE_UNKNOWN: String = "EE016"

    /** `register_mls_device`: the challenge was already consumed (EE017). */
    const val MLS_CHALLENGE_CONSUMED: String = "EE017"

    /** `register_mls_device`: the challenge expired before it was used (EE018). */
    const val MLS_CHALLENGE_EXPIRED: String = "EE018"

    /** `register_mls_device`: no possession proof was presented (EE019). */
    const val MLS_PROOF_MISSING: String = "EE019"

    /** `register_mls_device`: the ciphersuite is not ADR 0064's selection (EE020). */
    const val MLS_CIPHERSUITE_UNSUPPORTED: String = "EE020"

    /** `register_mls_device`: this account/device/key-version identity already exists (EE021). */
    const val MLS_DEVICE_IDENTITY_CONFLICT: String = "EE021"

    /** `revoke_mls_device`: the caller has no pending or active row for that device and version (EE022). */
    const val MLS_DEVICE_NOT_FOUND: String = "EE022"

    /** `mls_device_key_history` is append-only: any UPDATE is refused (EE023). */
    const val MLS_KEY_HISTORY_APPEND_ONLY: String = "EE023"
}
