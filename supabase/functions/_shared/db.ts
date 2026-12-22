// Database access for Edge Functions: public.wallet_svc_<name>(...) through the service-role
// client. RPC_SIGNATURES mirrors the SQL parameter names and types in
// supabase/migrations/202611050002_wallet_functions.sql exactly; handlers must pass exactly these
// named arguments (the unit-test fake and the psql test driver both enforce it).

import { type GetUserClient, supabaseAuth } from "./auth.ts";
import type { Db, Deps, Env } from "./http.ts";
import { bytesToHex } from "./qr.ts";

export type PgType = "uuid" | "int" | "bigint" | "text" | "bytea" | "boolean" | "timestamptz" | "numeric";

export const RPC_SIGNATURES: Readonly<Record<string, ReadonlyArray<readonly [string, PgType]>>> = {
  register_key: [["p_user", "uuid"], ["p_public_key", "bytea"], ["p_platform", "text"]],
  get_wallet: [["p_user", "uuid"]],
  open_events: [],
  create_topup: [
    ["p_user", "uuid"],
    ["p_amount", "bigint"],
    ["p_gateway", "text"],
    ["p_gateway_order_id", "text"],
  ],
  credit_topup: [["p_gateway_order_id", "text"], ["p_gateway_payment_id", "text"], ["p_amount", "bigint"]],
  topup_owner: [["p_topup", "uuid"]],
  register_till: [
    ["p_user", "uuid"],
    ["p_eid", "int"],
    ["p_vendor", "uuid"],
    ["p_device_id", "text"],
    ["p_public_key", "bytea"],
  ],
  till_context: [["p_till", "uuid"], ["p_user", "uuid"]],
  till_sync: [["p_till", "uuid"], ["p_user", "uuid"]],
  redeem: [
    ["p_till", "uuid"],
    ["p_user", "uuid"],
    ["p_kid", "bigint"],
    ["p_ctr", "bigint"],
    ["p_wid", "uuid"],
    ["p_eid", "int"],
    ["p_amount", "bigint"],
    ["p_order_id", "text"],
    ["p_signed_ts", "bigint"],
  ],
  till_payments: [["p_till", "uuid"], ["p_user", "uuid"], ["p_limit", "int"]],
  reverse_payment: [
    ["p_till", "uuid"],
    ["p_user", "uuid"],
    ["p_payment", "uuid"],
    ["p_pin", "text"],
    ["p_reason", "text"],
  ],
  freeze_wallet: [["p_user", "uuid"], ["p_wallet", "uuid"], ["p_reason", "text"]],
  unfreeze_wallet: [["p_user", "uuid"], ["p_wallet", "uuid"], ["p_reason", "text"]],
  close_event: [["p_user", "uuid"], ["p_eid", "int"], ["p_force", "boolean"]],
  settlement: [["p_user", "uuid"], ["p_eid", "int"]],
  key_for_verify: [["p_kid", "bigint"]],
  find_replay: [
    ["p_till", "uuid"],
    ["p_user", "uuid"],
    ["p_kid", "bigint"],
    ["p_ctr", "bigint"],
    ["p_order_id", "text"],
    ["p_amount", "bigint"],
  ],
  log_decline: [["p_till", "uuid"], ["p_code", "text"]],
  flags_for: [["p_user", "uuid"]],
  // 202611170005_admin_receive_test_tokens.sql
  admin_receive: [
    ["p_admin", "uuid"],
    ["p_kid", "bigint"],
    ["p_ctr", "bigint"],
    ["p_wid", "uuid"],
    ["p_eid", "bigint"],
    ["p_amount", "bigint"],
    ["p_order_id", "text"],
    ["p_signed_ts", "bigint"],
    ["p_party", "int"], // 202611170007_organizer_roles.sql
  ],
  admin_find_replay: [
    ["p_admin", "uuid"],
    ["p_kid", "bigint"],
    ["p_ctr", "bigint"],
    ["p_order_id", "text"],
    ["p_amount", "bigint"],
  ],
  admin_receipts: [["p_admin", "uuid"]],
  // 202611220012_gateway_orders.sql
  open_gateway_order: [
    ["p_user", "uuid"],
    ["p_kind", "text"],
    ["p_ref", "uuid"],
    ["p_amount", "bigint"],
    ["p_gateway", "text"],
    ["p_gateway_order_id", "text"],
    ["p_expires_at", "timestamptz"],
  ],
  credit_gateway_order: [["p_gateway_order_id", "text"], ["p_payment_id", "text"], ["p_amount", "bigint"], ["p_method", "text"]],
  gateway_order_status: [["p_gateway_order_id", "text"]],
  // 202611220013_gateway_checkout.sql
  gateway_ref_total: [["p_user", "uuid"], ["p_kind", "text"], ["p_ref", "uuid"]],
  checkout_customer: [["p_user", "uuid"], ["p_phone", "text"]],
  fail_gateway_order: [["p_gateway_order_id", "text"]],
  gateway_amount_alert: [
    ["p_gateway_order_id", "text"],
    ["p_payment_id", "text"],
    ["p_paid_amount", "numeric"],
    ["p_currency", "text"],
  ],
  payment_config: [],
  // 202612200033_payment_recheck.sql
  claim_gateway_checks: [["p_key", "text"], ["p_limit", "int"]],
  gateway_check_done: [["p_gateway_order_id", "text"]],
  // 202612200034_bank_refunds.sql
  gateway_refund_result: [["p_gateway_order_id", "text"], ["p_status", "text"]],
};

/** Postgres int4 range: an `int` argument outside it would make the SQL call fail (22003). */
export const PG_INT4_MIN = -2147483648;
export const PG_INT4_MAX = 2147483647;

/**
 * Validates an RPC call against RPC_SIGNATURES: known function, exactly the declared argument
 * names, and values of the right JS type (or null). `int` values must also fit int4, so no route
 * can turn an out-of-range number into a Postgres error. Throws Error on any mismatch.
 */
export function checkRpcArgs(name: string, args: Record<string, unknown>): ReadonlyArray<readonly [string, PgType]> {
  const sig = Object.hasOwn(RPC_SIGNATURES, name) ? RPC_SIGNATURES[name] : undefined;
  if (!sig) throw new Error(`rpc: unknown function ${name}`);
  const want = sig.map(([n]) => n).sort().join(",");
  const got = Object.keys(args).sort().join(",");
  if (want !== got) throw new Error(`rpc ${name}: expected args [${want}], got [${got}]`);
  for (const [n, t] of sig) {
    const v = args[n];
    if (v === null) continue;
    const okType = t === "int"
      ? typeof v === "number" && Number.isSafeInteger(v) && v >= PG_INT4_MIN && v <= PG_INT4_MAX
      : t === "bigint"
      ? typeof v === "number" && Number.isSafeInteger(v)
      : t === "boolean"
      ? typeof v === "boolean"
      : t === "bytea"
      ? typeof v === "string" && /^\\x([0-9a-f]{2})*$/.test(v)
      : t === "numeric"
      ? typeof v === "number" && Number.isFinite(v)
      : t === "timestamptz"
      ? typeof v === "string" && !Number.isNaN(Date.parse(v))
      : typeof v === "string";
    if (!okType) throw new Error(`rpc ${name}: bad value type for ${n} (${t})`);
  }
  return sig;
}

/** bytea arguments travel as Postgres hex text ("\x0401..."), which PostgREST casts to bytea. */
export function byteaArg(b: Uint8Array): string {
  return "\\x" + bytesToHex(b);
}

/** Minimal structural view of the supabase-js client used here (keeps npm out of unit tests). */
export interface RpcClient {
  rpc(fn: string, args: Record<string, unknown>): PromiseLike<{ data: unknown; error: { message?: string; code?: string } | null }>;
}

export class DbError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "DbError";
  }
}

/** Production Db: service-role supabase-js client -> public.wallet_svc_<name>. */
export function supabaseDb(client: RpcClient): Db {
  return {
    async rpc(name, args) {
      checkRpcArgs(name, args);
      const { data, error } = await client.rpc(`wallet_svc_${name}`, args);
      if (error) {
        // The message stays server-side (guard() logs it); the client only ever sees INTERNAL.
        throw new DbError(`wallet_svc_${name} failed: ${error.code ?? ""} ${error.message ?? ""}`.trim());
      }
      return data;
    },
  };
}

/** supabase-js createClient options for a stateless service-role client. */
export const SERVICE_CLIENT_OPTIONS = {
  auth: { persistSession: false, autoRefreshToken: false, detectSessionInUrl: false },
} as const;

/** Production deps from a service-role supabase-js client (index.ts creates the client). */
export function productionDeps(client: RpcClient & GetUserClient, env: Env): Deps {
  return { db: supabaseDb(client), auth: supabaseAuth(client), env, now: () => Date.now() };
}

/** SUPABASE_URL / SUPABASE_SERVICE_ROLE_KEY are injected by the Edge runtime. */
export function requireServiceEnv(env: Env): { url: string; key: string } {
  const url = env.SUPABASE_URL;
  const key = env.SUPABASE_SERVICE_ROLE_KEY;
  if (!url || !key) throw new Error("SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY must be set");
  return { url, key };
}
