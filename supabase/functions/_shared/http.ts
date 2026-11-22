// HTTP plumbing shared by the wallet, till and gateway-webhook Edge Functions:
// dependency shape, JSON responses, bounded body reading, routing and safe logging.
// No CORS (native app only). Never log request bodies: they can hold QR strings or PINs.

import { type Code, HttpError, isCode, messageFor } from "./errors.ts";

export interface AuthUser {
  id: string;
}

export interface Db {
  /** Calls public.wallet_svc_<name> with named arguments that match the SQL parameter names. */
  rpc(name: string, args: Record<string, unknown>): Promise<unknown>;
}

export interface Auth {
  /** Returns the confirmed, non-anonymous user for an access token, or null. */
  userFromJwt(token: string): Promise<AuthUser | null>;
}

export type Env = Record<string, string | undefined>;

export interface Deps {
  db: Db;
  auth: Auth;
  env: Env;
  /** Current time in milliseconds since the Unix epoch. */
  now(): number;
  /** fetch for outbound gateway calls (tests inject a mock); the global fetch when absent. */
  fetch?: typeof fetch;
}

export const MAX_BODY_BYTES = 8 * 1024;

// ---------------------------------------------------------------------------------------------
// Logging (structured, one JSON line). Tests can swap the sink.

export type LogFields = Record<string, string | number | boolean | null | undefined>;
type LogSink = (level: "info" | "warn" | "error", line: string) => void;

let sink: LogSink = (level, line) => {
  if (level === "error") console.error(line);
  else if (level === "warn") console.warn(line);
  else console.log(line);
};

export function setLogSink(s: LogSink): LogSink {
  const prev = sink;
  sink = s;
  return prev;
}

/** Callers pass only ids / codes (payment_id, kid, ctr, till_id, code); never QR strings or PINs. */
export function log(level: "info" | "warn" | "error", event: string, fields: LogFields = {}): void {
  try {
    sink(level, JSON.stringify({ level, event, ...fields }));
  } catch {
    // logging must never break a request
  }
}

// ---------------------------------------------------------------------------------------------
// Responses

const JSON_HEADERS = { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" };

export function json(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), { status, headers: { ...JSON_HEADERS, ...headers } });
}

export function ok(body: Record<string, unknown>): Response {
  return json(200, { ...body, ok: true });
}

export function errorResponse(code: Code, message?: string, status?: number, headers?: Record<string, string>): Response {
  const e = new HttpError(code, message, status, headers);
  return json(e.status, { ok: false, code: e.code, message: e.message }, e.headers ?? {});
}

/**
 * Maps a failed SQL result `{ok:false, code}` to an HttpError. Unknown codes become INTERNAL so
 * nothing unexpected reaches clients.
 */
export function sqlError(fn: string, result: unknown): HttpError {
  const code = (result as { code?: unknown } | null)?.code;
  if (isCode(code)) return new HttpError(code);
  log("error", "sql_unexpected_result", { fn });
  return new HttpError("INTERNAL");
}

/** Runs a handler body, converting HttpError to JSON and anything else to a generic 500. */
export async function guard(route: string, fn: () => Promise<Response>): Promise<Response> {
  try {
    return await fn();
  } catch (e) {
    if (e instanceof HttpError) {
      return json(e.status, { ok: false, code: e.code, message: e.message }, e.headers ?? {});
    }
    // Server-side only. Error messages from our code and the DB layer never contain QR strings.
    log("error", "unhandled", { route, error: e instanceof Error ? `${e.name}: ${e.message}` : "non-error thrown" });
    return json(500, { ok: false, code: "INTERNAL", message: messageFor("INTERNAL") });
  }
}

// ---------------------------------------------------------------------------------------------
// Request bodies

/** Reads the raw body, rejecting more than `limit` bytes with 400 BAD_REQUEST. */
export async function readBody(req: Request, limit = MAX_BODY_BYTES): Promise<Uint8Array> {
  const tooLarge = () => new HttpError("BAD_REQUEST", "Request body too large");
  const cl = req.headers.get("content-length");
  if (cl !== null) {
    if (!/^\d+$/.test(cl.trim())) throw new HttpError("BAD_REQUEST", "Bad content-length");
    if (Number(cl.trim()) > limit) throw tooLarge();
  }
  if (!req.body) return new Uint8Array(0);
  const reader = req.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.length;
      if (total > limit) {
        await reader.cancel().catch(() => {});
        throw tooLarge();
      }
      chunks.push(value);
    }
  } catch (e) {
    if (e instanceof HttpError) throw e;
    throw new HttpError("BAD_REQUEST", "Could not read request body");
  }
  const out = new Uint8Array(total);
  let off = 0;
  for (const c of chunks) {
    out.set(c, off);
    off += c.length;
  }
  return out;
}

const UTF8 = new TextDecoder("utf-8", { fatal: true });

/**
 * Parses a JSON object body. An empty body yields `{}` only when `allowEmpty`; anything that is
 * not valid UTF-8 JSON with an object at the root is 400 BAD_REQUEST.
 */
export function parseJsonObject(raw: Uint8Array, allowEmpty = false): Record<string, unknown> {
  if (raw.length === 0) {
    if (allowEmpty) return {};
    throw new HttpError("BAD_REQUEST", "JSON body required");
  }
  let v: unknown;
  try {
    v = JSON.parse(UTF8.decode(raw));
  } catch {
    throw new HttpError("BAD_REQUEST", "Malformed JSON");
  }
  if (v === null || typeof v !== "object" || Array.isArray(v)) {
    throw new HttpError("BAD_REQUEST", "JSON body must be an object");
  }
  return v as Record<string, unknown>;
}

// ---------------------------------------------------------------------------------------------
// Routing

/**
 * The route path after the function name. Accepts both the public form
 * "/functions/v1/<fn>/a/b" and the form the Edge runtime delivers, "/<fn>/a/b". Empty segments
 * are dropped and a trailing slash is ignored, so the result is "/" or "/a/b". Percent-escapes
 * are left as they are (ids are plain UUIDs / integers and are validated by each route).
 */
export function routePath(url: string, fn: string): string {
  let pathname: string;
  try {
    pathname = new URL(url).pathname;
  } catch {
    pathname = "/";
  }
  const segs = pathname.split("/").filter((s) => s.length > 0);
  let i = 0;
  if (segs[0] === "functions" && segs[1] === "v1") i = 2;
  if (segs[i] === fn) i++;
  return "/" + segs.slice(i).join("/");
}

export interface Route<C> {
  method: "GET" | "POST";
  /** Segments; a segment starting with ":" captures that path parameter. */
  pattern: string[];
  run: (ctx: C, params: Record<string, string>) => Promise<Response>;
}

export function route<C>(method: "GET" | "POST", path: string, run: Route<C>["run"]): Route<C> {
  return { method, pattern: path.split("/").filter((s) => s.length > 0), run };
}

/** Finds the route for a path; 404 when no pattern matches, 405 when only the method differs. */
export function matchRoute<C>(
  routes: Route<C>[],
  method: string,
  path: string,
): { route: Route<C>; params: Record<string, string> } {
  const segs = path.split("/").filter((s) => s.length > 0);
  const allowed: string[] = [];
  for (const r of routes) {
    if (r.pattern.length !== segs.length) continue;
    const params: Record<string, string> = {};
    let hit = true;
    for (let i = 0; i < segs.length; i++) {
      const p = r.pattern[i];
      if (p.startsWith(":")) params[p.slice(1)] = segs[i];
      else if (p !== segs[i]) {
        hit = false;
        break;
      }
    }
    if (!hit) continue;
    if (r.method === method) return { route: r, params };
    allowed.push(r.method);
  }
  if (allowed.length > 0) {
    throw new HttpError("BAD_REQUEST", "Method not allowed", 405, { allow: [...new Set(allowed)].join(", ") });
  }
  throw new HttpError("NOT_FOUND");
}

// ---------------------------------------------------------------------------------------------
// Validation helpers

const UUID_RE = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;

export function isUuid(x: unknown): x is string {
  return typeof x === "string" && UUID_RE.test(x);
}

export const PG_INT_MAX = 2147483647;

/** Integer token amounts and ids: safe integers only, never floats. */
export function isIntInRange(x: unknown, min: number, max: number): x is number {
  return typeof x === "number" && Number.isSafeInteger(x) && x >= min && x <= max;
}

export function requireUuid(x: unknown, what: string): string {
  if (!isUuid(x)) throw new HttpError("BAD_REQUEST", `Invalid ${what}`);
  return x.toLowerCase();
}

export function requireInt(x: unknown, what: string, min: number, max: number): number {
  if (!isIntInRange(x, min, max)) throw new HttpError("BAD_REQUEST", `Invalid ${what}`);
  return x;
}

export function optionalString(x: unknown, what: string, maxLen: number): string | null {
  if (x === undefined || x === null) return null;
  if (typeof x !== "string" || x.length > maxLen) throw new HttpError("BAD_REQUEST", `Invalid ${what}`);
  return x;
}

/** Ok-shaped jsonb from an RPC, else throws the mapped error. */
export function expectOk(fn: string, result: unknown): Record<string, unknown> {
  if (result !== null && typeof result === "object" && (result as { ok?: unknown }).ok === true) {
    return result as Record<string, unknown>;
  }
  if (result !== null && typeof result === "object" && (result as { ok?: unknown }).ok === false) {
    throw sqlError(fn, result);
  }
  log("error", "sql_unexpected_result", { fn });
  throw new HttpError("INTERNAL");
}

/** Returns a copy without the given keys (used to drop `ok` before re-wrapping). */
export function omit(o: Record<string, unknown>, ...keys: string[]): Record<string, unknown> {
  const r: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(o)) if (!keys.includes(k)) r[k] = v;
  return r;
}

// ---------------------------------------------------------------------------------------------
// Environment (documented in /.env.example)

export const ENV_KEYS = [
  "SUPABASE_URL",
  "SUPABASE_SERVICE_ROLE_KEY",
  "GATEWAY_MODE",
  "GATEWAY_WEBHOOK_SECRET",
  "CASHFREE_APP_ID",
  "CASHFREE_SECRET_KEY",
  "QR_MAX_AGE_S",
  "QR_MAX_FUTURE_S",
] as const;

/** Reads only the variables the wallet functions use. */
export function readEnv(): Env {
  const env: Env = {};
  for (const k of ENV_KEYS) env[k] = Deno.env.get(k);
  return env;
}
