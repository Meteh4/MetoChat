package com.metoly.metochat.core.network.media

/** Storage buckets of the app (supabase/migrations/20261009120000_media_messages.sql). */
public object StorageBuckets {

    /** Private; `<conversation_id>/<sender_id>/<client_id>/<file>`; immutable objects. */
    public const val CHAT_MEDIA: String = "chat-media"
}
