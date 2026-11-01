// Copyright MetoChat contributors.
// A silent read/clear carries only routing IDs and an ordered MLS cursor, never message content.

/** Older legacy triggers have no protocol. An MLS read/clear MUST provide the positive committed
 * delivery order so a delayed push cannot dismiss a newer alert on Android or iOS. */
export function conversationReadData(
  conversationId: string,
  event: Record<string, unknown>,
): Record<string, string> | null {
  const base = { type: "conversation_read", conversation_id: conversationId };
  if (event.protocol === undefined) return base;
  if (event.protocol !== "mls") return null;
  const order = event.read_delivery_order;
  if (typeof order !== "number" || !Number.isSafeInteger(order) || order < 1) return null;
  return { ...base, protocol: "mls", read_delivery_order: String(order) };
}
