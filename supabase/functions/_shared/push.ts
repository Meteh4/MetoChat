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
}
