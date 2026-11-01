// The DSAR worker only packages opaque MLS wires that its service-role RPC authorizes for the
// job owner. The server cannot validate their MLS signer or decrypt any message or media.
// Keep this standalone so boundary checks can be exercised without starting the Edge worker.

export interface MlsExportParticipation {
  conversation_id: string;
  mls_join_delivery_order: number | string;
  mls_clear_delivery_order: number | string;
}

export interface MlsExportRosterMember {
  user_id: string;
  device_id: string;
  revision: number;
  signature_key: string;
  credential_identity: string;
}

export interface MlsExportWire {
  id: string;
  conversation_id: string;
  sender_id: string;
  sender_device_id: string;
  client_id: string;
  group_id: string;
  epoch: number;
  membership_revision: number;
  wire_version: number;
  wire: string;
  roster: MlsExportRosterMember[];
  created_at: string;
  delivery_order: number;
}

function safeOrder(raw: unknown): number {
  const value = typeof raw === "string" && /^(0|[1-9][0-9]*)$/.test(raw)
    ? BigInt(raw)
    : raw;
  if (typeof value === "bigint") {
    if (value > BigInt(Number.MAX_SAFE_INTEGER)) throw new Error("MLS export order is too large");
    return Number(value);
  }
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 0) {
    throw new Error("Invalid MLS export order");
  }
  return value;
}

/** Use order, never timestamps: PostgreSQL transaction-start times can invert on commit. */
export function mlsExportBoundary(participation: MlsExportParticipation): number {
  return Math.max(
    safeOrder(participation.mls_join_delivery_order),
    safeOrder(participation.mls_clear_delivery_order),
  );
}

/** Strictly check every page even though the SQL service-role RPC applies the same membership
 * and order bounds. Never include arbitrary server fields in a downloadable archive. */
export function validateMlsExportPage(
  raw: unknown,
  conversationId: string,
  floor: number,
  after: number | null,
  limit: number,
): MlsExportWire[] {
  if (!Array.isArray(raw) || raw.length > limit || !Number.isSafeInteger(floor) || floor < 0 ||
      (after !== null && (!Number.isSafeInteger(after) || after < floor))) {
    throw new Error("Invalid MLS export page");
  }
  let lastOrder = after ?? floor;
  return raw.map((item: unknown) => {
    if (item === null || typeof item !== "object") throw new Error("Invalid MLS export wire");
    const row = item as Record<string, unknown>;
    const order = safeOrder(row.delivery_order);
    if (row.conversation_id !== conversationId || order <= lastOrder ||
        row.wire_version !== 1 || !Array.isArray(row.roster) ||
        typeof row.epoch !== "number" || !Number.isSafeInteger(row.epoch) || row.epoch < 1 ||
        typeof row.membership_revision !== "number" ||
        !Number.isSafeInteger(row.membership_revision) || row.membership_revision < 1 ||
        !["id", "sender_id", "sender_device_id", "client_id", "group_id", "wire", "created_at"]
          .every((field) => typeof row[field] === "string" && (row[field] as string).length > 0)
    ) {
      throw new Error("Invalid MLS export wire");
    }
    const roster = (row.roster as unknown[]).map((rawMember): MlsExportRosterMember => {
      if (rawMember === null || typeof rawMember !== "object") {
        throw new Error("Invalid MLS export roster");
      }
      const member = rawMember as Record<string, unknown>;
      const revision = safeOrder(member.revision);
      if (revision < 1 || !["user_id", "device_id", "signature_key", "credential_identity"]
        .every((field) => typeof member[field] === "string" && (member[field] as string).length > 0)
      ) {
        throw new Error("Invalid MLS export roster");
      }
      return {
        user_id: member.user_id as string,
        device_id: member.device_id as string,
        revision,
        signature_key: member.signature_key as string,
        credential_identity: member.credential_identity as string,
      };
    });
    lastOrder = order;
    return {
      id: row.id as string,
      conversation_id: conversationId,
      sender_id: row.sender_id as string,
      sender_device_id: row.sender_device_id as string,
      client_id: row.client_id as string,
      group_id: row.group_id as string,
      epoch: row.epoch,
      membership_revision: row.membership_revision,
      wire_version: 1,
      wire: row.wire as string,
      roster,
      created_at: row.created_at as string,
      delivery_order: order,
    };
  });
}
