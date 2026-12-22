// deno test --allow-read _shared/db_test.ts   (from supabase/functions)
import { byteaArg, checkRpcArgs, DbError, RPC_SIGNATURES, supabaseDb } from "./db.ts";
import { assert, assertEquals, assertRejects } from "./testing/assert.ts";

// Later migrations override earlier ones by name (create_topup is re-declared with 4 args in
// 202611170002; the 5-arg legacy overload stays in SQL but the edge layer no longer calls it).
const MIGRATIONS = [
  "202611050002_wallet_functions.sql",
  "202611170002_universal_tokens_functions.sql",
  "202611170005_admin_receive_test_tokens.sql",
  "202611170007_organizer_roles.sql",
  "202611220012_gateway_orders.sql",
  "202611220013_gateway_checkout.sql",
  "202612200033_payment_recheck.sql",
  "202612200034_bank_refunds.sql",
].map((f) => new URL(`../../migrations/${f}`, import.meta.url));

Deno.test("db: RPC_SIGNATURES match public.wallet_svc_* in the migration exactly (names, order, types)", async () => {
  const re = /create function public\.wallet_svc_(\w+)\s*\(([^)]*)\)/g;
  const found: Record<string, [string, string][]> = {};
  for (const url of MIGRATIONS) {
    const sql = await Deno.readTextFile(url);
    for (const m of sql.matchAll(re)) {
      const params = m[2].split(",").map((s) => s.trim()).filter(Boolean).map((p) => {
        const [name, type] = p.split(/\s+/);
        return [name, type === "boolean" ? "boolean" : type] as [string, string];
      });
      found[m[1]] = params;
    }
  }
  assertEquals(Object.keys(found).sort(), [...Object.keys(RPC_SIGNATURES), "expire_lots"].sort(), "function set");
  for (const [name, params] of Object.entries(found)) {
    if (name === "expire_lots") continue; // cron-only, not an edge RPC
    assertEquals(RPC_SIGNATURES[name].map(([n, t]) => [n, t]), params, name);
  }
});

Deno.test("db: checkRpcArgs enforces names and value types", () => {
  checkRpcArgs("redeem", { p_till: "t", p_user: "u", p_kid: 1, p_ctr: 0, p_wid: "w", p_eid: 1, p_amount: 5, p_order_id: "o", p_signed_ts: 1 });
  checkRpcArgs("open_events", {});
  checkRpcArgs("gateway_amount_alert", { p_gateway_order_id: "o", p_payment_id: "p", p_paid_amount: 499.5, p_currency: "INR" });
  checkRpcArgs("open_gateway_order", {
    p_user: "u", p_kind: "order", p_ref: "r", p_amount: 1, p_gateway: "g", p_gateway_order_id: "o", p_expires_at: "2026-11-22T10:00:00.000Z",
  });
  checkRpcArgs("reverse_payment", { p_till: "t", p_user: "u", p_payment: "p", p_pin: "1", p_reason: null });
  const bad: [string, Record<string, unknown>][] = [
    ["nope", {}],
    ["__proto__", {}],
    ["get_wallet", {}],
    ["get_wallet", { p_user: "u", extra: 1 }],
    ["get_wallet", { user: "u" }],
    ["key_for_verify", { p_kid: "1" }],
    ["key_for_verify", { p_kid: 1.5 }],
    ["register_key", { p_user: "u", p_public_key: "0400", p_platform: "android" }],
    ["close_event", { p_user: "u", p_eid: 1, p_force: "true" }],
    ["gateway_amount_alert", { p_gateway_order_id: "o", p_payment_id: "p", p_paid_amount: "1.5", p_currency: "INR" }],
    ["gateway_amount_alert", { p_gateway_order_id: "o", p_payment_id: "p", p_paid_amount: Number.NaN, p_currency: "INR" }],
    ["open_gateway_order", { p_user: "u", p_kind: "order", p_ref: "r", p_amount: 1, p_gateway: "g", p_gateway_order_id: "o", p_expires_at: "soon" }],
    ["open_gateway_order", { p_user: "u", p_kind: "order", p_ref: "r", p_amount: 1, p_gateway: "g", p_gateway_order_id: "o", p_expires_at: 5 }],
  ];
  for (const [n, a] of bad) {
    let threw = false;
    try {
      checkRpcArgs(n, a);
    } catch {
      threw = true;
    }
    assert(threw, `${n} ${JSON.stringify(a)}`);
  }
});

Deno.test("db: int arguments must fit int4 (a bigger number would be a Postgres 22003 -> 500)", () => {
  const redeemArgs = (eid: number) => ({ p_till: "t", p_user: "u", p_kid: 1, p_ctr: 0, p_wid: "w", p_eid: eid, p_amount: 5, p_order_id: "o", p_signed_ts: 1 });
  for (const eid of [2147483647, -2147483648, 0, 1]) checkRpcArgs("redeem", redeemArgs(eid));
  for (const eid of [2147483648, -2147483649, 2 ** 32, Number.MAX_SAFE_INTEGER]) {
    let threw = false;
    try {
      checkRpcArgs("redeem", redeemArgs(eid));
    } catch {
      threw = true;
    }
    assert(threw, `p_eid ${eid}`);
  }
  // bigint parameters keep the full safe-integer range.
  checkRpcArgs("key_for_verify", { p_kid: Number.MAX_SAFE_INTEGER });
  checkRpcArgs("find_replay", { p_till: "t", p_user: "u", p_kid: 2 ** 40, p_ctr: 2 ** 33, p_order_id: "o", p_amount: 450 });
  checkRpcArgs("log_decline", { p_till: "t", p_code: "BAD_QR" });
  checkRpcArgs("till_payments", { p_till: "t", p_user: "u", p_limit: 20 });
});

Deno.test("db: byteaArg is Postgres hex text", () => {
  assertEquals(byteaArg(new Uint8Array([4, 0, 255])), "\\x0400ff");
});

Deno.test("db: supabaseDb prefixes wallet_svc_, returns data, and turns errors into DbError", async () => {
  const seen: [string, unknown][] = [];
  const db = supabaseDb({
    rpc(fn, args) {
      seen.push([fn, args]);
      if (fn === "wallet_svc_get_wallet") return Promise.resolve({ data: { ok: true }, error: null });
      return Promise.resolve({ data: null, error: { code: "42883", message: "function does not exist" } });
    },
  });
  assertEquals(await db.rpc("get_wallet", { p_user: "u" }), { ok: true });
  assertEquals(seen[0], ["wallet_svc_get_wallet", { p_user: "u" }]);
  const e = await assertRejects(() => db.rpc("open_events", {}));
  assert(e instanceof DbError);
  await assertRejects(() => db.rpc("get_wallet", { wrong: 1 }), "bad args never reach the client");
  assertEquals(seen.length, 2);
});
