// Copyright MetoChat contributors.
// PostgREST access with the service role. The function reads the tables the triggers cannot know
// about (participants, devices, preferences) and is the only place where push decisions are made.

import type { PushConfig } from "./config.ts";

export class RestClient {
  private readonly headers: Record<string, string>;

  constructor(private readonly config: PushConfig) {
    this.headers = {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
    };
  }

  /** `select` with an explicit column list and filters (PROJECT_RULES §8.4 forbids `select=*`). */
  async select<T>(table: string, query: Record<string, string>): Promise<T[]> {
    const search = new URLSearchParams(query).toString();
    const response = await fetch(`${this.config.restUrl}/rest/v1/${table}?${search}`, { headers: this.headers });
    if (!response.ok) {
      throw new Error(`Reading ${table} failed with ${response.status}: ${await response.text()}`);
    }
    return await response.json() as T[];
  }

  /** Calls a `security definer` RPC. */
  async rpc<T>(name: string, args: Record<string, unknown>): Promise<T> {
    const response = await fetch(`${this.config.restUrl}/rest/v1/rpc/${name}`, {
      method: "POST",
      headers: this.headers,
      body: JSON.stringify(args),
    });
    if (!response.ok) {
      throw new Error(`Calling ${name} failed with ${response.status}: ${await response.text()}`);
    }
    const text = await response.text();
    return (text.length > 0 ? JSON.parse(text) : null) as T;
  }

  async delete(table: string, query: Record<string, string>): Promise<void> {
    const search = new URLSearchParams(query).toString();
    const response = await fetch(`${this.config.restUrl}/rest/v1/${table}?${search}`, {
      method: "DELETE",
      headers: this.headers,
    });
    if (!response.ok) {
      throw new Error(`Deleting from ${table} failed with ${response.status}: ${await response.text()}`);
    }
  }
}

/** Values inside a PostgREST `in.(…)` filter; uuid literals never need quoting. */
export function inFilter(values: readonly string[]): string {
  return `in.(${values.join(",")})`;
}
