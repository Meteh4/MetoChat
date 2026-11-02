// Copyright MetoChat contributors.
// MLS pushes deliberately know only the transport envelope's public IDs/order and the chat kind.
// Never add wire, roster, ciphertext, group title, actual sender name, decrypted preview or
// file path to a provider payload. A device may show decrypted content after native authentication.

import type { PushNotification } from "../_shared/push.ts";

/** Old database message/roster events can still be queued by pg_net or a privileged job.
 * The first-release handler must not even fetch their plaintext rows before deciding to
 * ignore them. A legacy/orderless read must not dismiss a newer MLS notification either. */
export function ignoreLegacyChatPushEvent(event: Record<string, unknown>): boolean {
  return event.type === "message" || event.type === "group_member_added" ||
    (event.type === "conversation_read" && event.protocol !== "mls");
}

export interface MlsPushRow {
  id: string;
  conversation_id: string;
  sender_id: string;
  client_id: string;
  created_at: string;
  delivery_order: number;
}

/** The reserved UUIDv8 `8e2e` tag is the only public action hint; never decode MLS content
 * here. A delayed/spoofed webhook must not reinstate a suppressed alert. */
export function isSilentMlsAction(clientId: unknown): boolean {
  return typeof clientId === "string" &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-8e2e-[0-9a-f]{4}-[0-9a-f]{12}$/.test(clientId);
}

export interface MlsParticipantRow {
  user_id: string;
  muted_until: string | null;
  mls_join_delivery_order: number;
  mls_read_delivery_order: number;
  mls_clear_delivery_order: number;
}

export interface MlsPreferenceRow {
  user_id: string;
  messages_enabled: boolean;
  groups_enabled: boolean;
}

/** The joined-at timestamp is not MLS commit order; only the per-chat delivery cursor is. */
export function eligibleMlsRecipients(
  message: MlsPushRow,
  participants: MlsParticipantRow[],
  preferences: MlsPreferenceRow[],
  isGroup: boolean,
  now: number,
): string[] {
  if (
    isSilentMlsAction(message.client_id) ||
    !Number.isSafeInteger(message.delivery_order) || message.delivery_order < 1
  ) return [];
  const switches = new Map(preferences.map((row) => [
    row.user_id,
    isGroup ? row.groups_enabled : row.messages_enabled,
  ]));
  return participants.filter((participant) =>
    participant.user_id !== message.sender_id &&
    Number.isSafeInteger(participant.mls_join_delivery_order) &&
    Number.isSafeInteger(participant.mls_read_delivery_order) &&
    Number.isSafeInteger(participant.mls_clear_delivery_order) &&
    participant.mls_join_delivery_order >= 0 &&
    participant.mls_read_delivery_order >= 0 &&
    participant.mls_clear_delivery_order >= 0 &&
    Math.max(
        participant.mls_join_delivery_order,
        participant.mls_read_delivery_order,
        participant.mls_clear_delivery_order,
      ) < message.delivery_order &&
    (participant.muted_until === null ||
      Date.parse(participant.muted_until) <= now) &&
    (switches.get(participant.user_id) ?? true)
  ).map((participant) => participant.user_id);
}

/** Recipient comes from the service-role device lookup, never the untrusted event. A former
 * account's delayed push must not be applied to the current signed-in installation. */
export function bindMlsRecipientData(data: Record<string, string>, recipientId: string): Record<string, string> {
  return data.protocol === "mls" ? { ...data, recipient_id: recipientId } : data;
}

/** A generic notification is always safe even with previews enabled or no native MLS store. */
export function mlsNotification(
  message: MlsPushRow,
  isGroup: boolean,
): Omit<PushNotification, "badge"> {
  return {
    title: "MetoChat",
    body: "New encrypted message",
    data: {
      type: "message",
      protocol: "mls",
      conversation_id: message.conversation_id,
      message_id: message.id,
      // A delayed read/clear push may dismiss only messages at or below its committed cursor.
      delivery_order: `${message.delivery_order}`,
      deep_link: `metochat://chat/${message.conversation_id}`,
      conversation_kind: isGroup ? "group" : "direct",
      message_kind: "encrypted",
      // The Android thread uses a generic sender label, not an untrusted server profile.
      sender_name: "MetoChat",
      preview: "New encrypted message",
      sent_at: `${Date.parse(message.created_at)}`,
    },
    collapseKey: `conversation:${message.conversation_id}`,
  };
}
