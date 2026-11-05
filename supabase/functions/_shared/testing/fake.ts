// Fakes for handler unit tests: a Db that enforces RPC_SIGNATURES, a token -> user Auth, and
// request builders for both the public and the runtime URL forms.

import { checkRpcArgs } from "../db.ts";
import type { AuthUser, Deps, Env } from "../http.ts";
import { type TestKey, tillHeaders } from "./crypto.ts";

export type RpcHandler = (args: Record<string, unknown>) => unknown | Promise<unknown>;

export class FakeDb {
  readonly calls: { name: string; args: Record<string, unknown> }[] = [];
  constructor(public handlers: Record<string, RpcHandler> = {}) {}

  rpc = async (name: string, args: Record<string, unknown>): Promise<unknown> => {
    checkRpcArgs(name, args); // exact SQL parameter names and value types
    this.calls.push({ name, args });
    const h = this.handlers[name];
    if (!h) throw new Error(`FakeDb: no handler for ${name}`);
    return await h(args);
  };

  called(name: string): { name: string; args: Record<string, unknown> }[] {
    return this.calls.filter((c) => c.name === name);
  }
}

export class FakeAuth {
  readonly tokens = new Map<string, AuthUser>();
  add(token: string, id: string): this {
    this.tokens.set(token, { id });
    return this;
  }
  userFromJwt = (token: string): Promise<AuthUser | null> => Promise.resolve(this.tokens.get(token) ?? null);
}

export function makeDeps(db: { rpc: Deps["db"]["rpc"] }, auth: FakeAuth, env: Env = {}, nowMs = Date.now()): Deps & { clock: { ms: number } } {
  const clock = { ms: nowMs };
  return { db, auth, env, now: () => clock.ms, clock };
}

export interface ReqOpts {
  token?: string | null;
  body?: unknown; // object -> JSON; string / Uint8Array -> raw
  headers?: Record<string, string>;
  /** Use the runtime path form "/<fn>/..." instead of "/functions/v1/<fn>/...". */
  short?: boolean;
  query?: string;
}

export function rawBody(body: unknown): Uint8Array {
  if (body === undefined) return new Uint8Array(0);
  if (body instanceof Uint8Array) return body;
  if (typeof body === "string") return new TextEncoder().encode(body);
  return new TextEncoder().encode(JSON.stringify(body));
}

export function makeReq(fn: string, method: string, path: string, o: ReqOpts = {}): Request {
  const base = o.short ? `http://edge.local/${fn}` : `http://edge.local/functions/v1/${fn}`;
  const headers: Record<string, string> = { ...(o.headers ?? {}) };
  if (o.token !== null) headers["authorization"] = `Bearer ${o.token ?? "tok-user"}`;
  const b = rawBody(o.body);
  const init: RequestInit = { method, headers };
  if (method !== "GET" && method !== "HEAD") init.body = new Uint8Array(b);
  return new Request(base + (path === "/" ? "" : path) + (o.query ?? ""), init);
}

/** A till-signed request: signs exactly the bytes that are sent. */
export async function makeTillReq(
  fn: string,
  method: string,
  path: string,
  key: TestKey,
  tillId: string,
  tsS: number,
  o: ReqOpts = {},
): Promise<Request> {
  const b = method === "GET" ? new Uint8Array(0) : rawBody(o.body);
  const h = await tillHeaders(key, tillId, method, path, b, tsS);
  return makeReq(fn, method, path, { ...o, body: b, headers: { ...h, ...(o.headers ?? {}) } });
}

export async function bodyOf(res: Response): Promise<Record<string, unknown>> {
  return await res.json();
}
