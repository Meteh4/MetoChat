// Copyright MetoChat contributors.
// What both push providers have in common.

/** Result of one delivery attempt. `invalid` retires the stored device row. */
export type PushResult = "sent" | "invalid" | "failed";

/** The notification a provider turns into its own payload. */
export interface PushNotification {
  title: string;
  body: string;
  /** Extra key/value pairs the app reads when the notification is tapped. */
  data: Record<string, string>;
  /** Groups the notifications of one conversation (FCM collapse key, APNs `apns-collapse-id`). */
  collapseKey: string;
  /** App icon badge after this notification (unread messages of the recipient). */
  badge: number;
  /**
   * Optional ciphertext already held by Supabase, for the iOS service extension. Only send for
   * preview-enabled recipients and only when it fits APNs's four-KiB limit. Never put message
   * plaintext, media keys or a login token in this object.
   */
  sealedMessage?: {
    recipient_id: string;
    client_id: string;
    ciphertext: string;
    nonce: string;
    sender_key_id: string;
    signature: string | null;
    group_epoch: number | null;
  };
  /**
   * A push nobody sees: no alert, no sound, normal priority. The app acts on `data` alone — today it
   * dismisses the notifications of a conversation the user read on another device (ADR 0023) — so
   * `title` and `body` are ignored.
   */
  silent?: boolean;
}
