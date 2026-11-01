@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.media

/** Storage bucket names; each bucket is provisioned by its feature's Supabase migration. */
public object StorageBuckets {

    /** Private; `<conversation_id>/<sender_id>/<client_id>/<file>`; immutable message objects. */
    public const val CHAT_MEDIA: String = "chat-media"

    /** Private MLS ciphertext only; a `mls/` client routing prefix is stripped before Storage. */
    public const val MLS_MEDIA: String = "mls-media"

    /** Private account-owned sticker originals, stored at `<user_id>/<pack_id>/<sticker_id>.<ext>`. */
    public const val STICKER_LIBRARY: String = "sticker-library"

    /**
     * Public profile photos at `<user_id>/<photo_id>.jpg`: every upload gets a new path, so the URL
     * stored in `profiles.avatar_url` may be cached forever; the previous object is deleted afterward.
     */
    public const val AVATARS: String = "avatars"

    /**
     * Private DSAR personal data export archives at `<user_id>/<job_id>/metochat-export-<date>.zip`
     * (`20261031120000_dsar_data_export.sql`, ADR 0037).
     */
    public const val DSAR_EXPORTS: String = "dsar-exports"
}
