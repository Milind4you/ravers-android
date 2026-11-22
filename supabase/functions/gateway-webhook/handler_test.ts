// Unit tests for the gateway-webhook function with fake deps.
// deno test --allow-read gateway-webhook/handler_test.ts   (from supabase/functions)

import { hmacSha256Hex } from "../_shared/gateway.ts";
import { setLogSink } from "../_shared/http.ts";
import { assertEquals, assertMatch } from "../_shared/testing/assert.ts";
import { bodyOf, FakeAuth, FakeDb, makeDeps, rawBody } from "../_shared/testing/fake.ts";
import { handle } from "./handler.ts";

setLogSink(() => {});

const SECRET = "test-webhook-secret";
const ENV = { GATEWAY_MODE: "dummy", GATEWAY_WEBHOOK_SECRET: SECRET };
const EVT = { event: "payment.captured", order_id: "dummy_order_abc", payment_id: "dummy_pay_1", amount: 500 };

const PAID = { ok: true, replay: false, id: "g", kind: "topup", ref_id: "t", status: "paid", balance: 500 };

function setup(credit: (a: Record<string, unknown>) => unknown = () => PAID, env: Record<string, string | undefined> = ENV) {
  const db = new FakeDb({
    credit_gateway_order: credit,
    gateway_amount_alert: () => ({ ok: false, code: "AMOUNT_MISMATCH" }),
  });
  const deps = makeDeps(db, new FakeAuth(), env);
  const post = async (body: unknown, sig?: string | null, o: { method?: string; path?: string; secret?: string } = {}) => {
    const raw = rawBody(body);
    const headers: Record<string, string> = {};
    const s = sig === undefined ? await hmacSha256Hex(o.secret ?? SECRET, raw) : sig;
    if (s !== null) headers["x-gateway-signature"] = s;
    const method = o.method ?? "POST";
    const res = await handle(
      new Request(`http://edge.local/functions/v1/gateway-webhook${o.path ?? ""}`, {
        method,
        headers,
        body: method === "GET" ? undefined : new Uint8Array(raw),
      }),
      deps,
    );
    return { status: res.status, body: await bodyOf(res) };
  };
  return { db, post };
}

Deno.test("webhook: good HMAC credits the gateway order (no JWT needed, no flag check)", async () => {
  const { post, db } = setup();
  const r = await post(EVT);
  assertEquals(r.status, 200);
  assertEquals(r.body, { status: "paid", replay: false, ok: true });
  assertEquals(db.calls.map((c) => c.name), ["credit_gateway_order"]);
  assertEquals(db.calls[0].args, { p_gateway_order_id: "dummy_order_abc", p_payment_id: "dummy_pay_1", p_amount: 500, p_method: null });
  await post({ ...EVT, method: "card" });
  assertEquals(db.calls[1].args.p_method, "card");
});

Deno.test("webhook: upper-case hex signature accepted; both path forms work", async () => {
  const { post } = setup();
  const sig = (await hmacSha256Hex(SECRET, rawBody(EVT))).toUpperCase();
  assertEquals((await post(EVT, sig)).status, 200);
  assertEquals((await post(EVT, undefined, { path: "/" })).status, 200);
});

Deno.test("webhook: bad / missing / wrong-secret / truncated signature -> 401, nothing credited", async () => {
  const { post, db } = setup();
  const good = await hmacSha256Hex(SECRET, rawBody(EVT));
  for (const [name, sig, o] of [
    ["missing", null, {}],
    ["empty", "", {}],
    ["wrong secret", undefined, { secret: "other" }],
    ["truncated", good.slice(0, 63), {}],
    ["flipped", good.slice(0, 63) + (good[63] === "0" ? "1" : "0"), {}],
    ["not hex", "z".repeat(64), {}],
  ] as const) {
    const r = await post(EVT, sig as string | null | undefined, o);
    assertEquals(r.status, 401, name);
    assertMatch(r.body, { ok: false, code: "UNAUTHENTICATED" });
  }
  // A signature over different bytes (same JSON, different whitespace) is rejected.
  const r = await post(JSON.stringify(EVT, null, 2), good);
  assertEquals(r.status, 401, "signature is over the raw bytes");
  assertEquals(db.calls.length, 0);
});

Deno.test("webhook: a duplicate is 200 with no second credit (the SQL replay passes through)", async () => {
  let n = 0;
  const { post } = setup(() => ({ ...PAID, replay: n++ > 0 }));
  assertEquals((await post(EVT)).body, { status: "paid", replay: false, ok: true });
  const again = await post(EVT);
  assertEquals(again.status, 200);
  assertEquals(again.body, { status: "paid", replay: true, ok: true });
});

Deno.test("webhook: malformed payloads -> 400; other events ignored", async () => {
  const { post, db } = setup();
  for (const body of ["{", "[]", { ...EVT, amount: 500.5 }, { ...EVT, amount: "500" }, { ...EVT, amount: 0 }, { ...EVT, order_id: "" }, { ...EVT, payment_id: "a b" }, { order_id: "x" }]) {
    const r = await post(body);
    assertEquals(r.status, 400, JSON.stringify(body));
  }
  const r = await post({ event: "payment.failed", order_id: "x" });
  assertEquals(r.status, 200);
  assertEquals(r.body, { status: "ignored", ok: true });
  assertEquals(db.calls.length, 0);
});

Deno.test("webhook: final SQL refusals are 200 so the gateway stops retrying; DB failures are 500", async () => {
  for (const code of ["TOPUP_INVALID", "NOT_FOUND", "AMOUNT_MISMATCH", "BAD_REQUEST"]) {
    const { post } = setup(() => ({ ok: false, code }));
    const r = await post(EVT);
    assertEquals(r.status, 200, code);
    assertEquals(r.body, { status: "refused", code, ok: true });
  }
  for (const credit of [() => Promise.reject(new Error("connection reset")), () => ({ weird: true }), () => null]) {
    const { post } = setup(credit);
    const r = await post(EVT);
    assertEquals(r.status, 500, "transient: retried");
    assertMatch(r.body, { ok: false, code: "INTERNAL" });
  }
});

Deno.test("webhook: not configured (mode or secret) -> 503", async () => {
  for (const env of [{}, { GATEWAY_MODE: "live", GATEWAY_WEBHOOK_SECRET: SECRET }, { GATEWAY_MODE: "dummy" }, { GATEWAY_MODE: "dummy", GATEWAY_WEBHOOK_SECRET: "" }, { GATEWAY_MODE: "cashfree_sandbox" }]) {
    const { post, db } = setup(undefined, env);
    const r = await post(EVT);
    assertEquals(r.status, 503, JSON.stringify(env));
    assertEquals(db.calls.length, 0);
  }
});

Deno.test("webhook: method / route / size errors", async () => {
  const { post } = setup();
  assertEquals((await post(EVT, undefined, { method: "GET" })).status, 405);
  assertEquals((await post(EVT, undefined, { method: "PUT" })).status, 405);
  assertEquals((await post(EVT, undefined, { path: "/x" })).status, 404);
  const big = { ...EVT, pad: "x".repeat(9000) };
  const r = await post(big);
  assertEquals(r.status, 400);
  assertMatch(r.body, { code: "BAD_REQUEST" });
});

// ---------------------------------------------------------------------------------------------
// Cashfree mode: signed with the secret key, no GATEWAY_WEBHOOK_SECRET needed

const CF_SECRET = "fake_cashfree_secret_for_tests";
const CF_ENV = { GATEWAY_MODE: "cashfree_sandbox", CASHFREE_APP_ID: "fake_app", CASHFREE_SECRET_KEY: CF_SECRET, SUPABASE_URL: "https://proj.example.test" };
const NOW = 1_800_000_000_000;

async function cfSign(ts: string, raw: Uint8Array, secret = CF_SECRET): Promise<string> {
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const data = new Uint8Array([...new TextEncoder().encode(ts), ...raw]);
  return btoa(String.fromCharCode(...new Uint8Array(await crypto.subtle.sign("HMAC", key, data))));
}

const cfEvent = (orderAmount: unknown = 499, over: Record<string, unknown> = {}) => ({
  type: "PAYMENT_SUCCESS_WEBHOOK",
  data: {
    order: { order_id: "0e000000-0000-4000-8000-000000000123", order_amount: orderAmount, order_currency: "INR" },
    payment: { cf_payment_id: "5114915102", payment_status: "SUCCESS", payment_amount: orderAmount, payment_group: "credit_card", ...over },
  },
});

function cfSetup(credit: (a: Record<string, unknown>) => unknown = () => ({ ...PAID, kind: "order", balance: undefined })) {
  const db = new FakeDb({ credit_gateway_order: credit, gateway_amount_alert: () => ({ ok: false, code: "AMOUNT_MISMATCH" }) });
  const deps = makeDeps(db, new FakeAuth(), CF_ENV, NOW);
  const post = async (body: unknown, o: { ts?: string; secret?: string; sig?: string } = {}) => {
    const raw = rawBody(body);
    const ts = o.ts ?? String(NOW);
    const sig = o.sig ?? await cfSign(ts, raw, o.secret);
    const res = await handle(
      new Request("http://edge.local/functions/v1/gateway-webhook", {
        method: "POST",
        body: new Uint8Array(raw),
        headers: { "x-webhook-timestamp": ts, "x-webhook-signature": sig },
      }),
      deps,
    );
    return { status: res.status, body: await bodyOf(res) };
  };
  return { db, post };
}

Deno.test("webhook (cashfree): no GATEWAY_WEBHOOK_SECRET needed; credits with the mapped method", async () => {
  const { post, db } = cfSetup();
  const r = await post(cfEvent());
  assertEquals(r.status, 200, JSON.stringify(r.body));
  assertEquals(r.body, { status: "paid", replay: false, ok: true });
  assertEquals(db.calls[0].args, {
    p_gateway_order_id: "0e000000-0000-4000-8000-000000000123",
    p_payment_id: "5114915102",
    p_amount: 499,
    p_method: "card",
  });
});

Deno.test("webhook (cashfree): invalid / stale / wrong-key signature -> 401, nothing credited", async () => {
  const { post, db } = cfSetup();
  assertEquals((await post(cfEvent(), { secret: "other" })).status, 401, "wrong key");
  assertEquals((await post(cfEvent(), { sig: "AAAA" })).status, 401, "garbage");
  assertEquals((await post(cfEvent(), { ts: String(NOW - 6 * 60 * 1000) })).status, 401, "stale");
  assertEquals(db.calls.length, 0);
});

Deno.test("webhook (cashfree): duplicate delivery -> 200, one credit (replay)", async () => {
  let n = 0;
  const { post, db } = cfSetup(() => ({ ...PAID, kind: "order", balance: undefined, replay: n++ > 0 }));
  assertEquals((await post(cfEvent())).body, { status: "paid", replay: false, ok: true });
  const dup = await post(cfEvent());
  assertEquals(dup.status, 200);
  assertEquals(dup.body, { status: "paid", replay: true, ok: true });
  assertEquals(db.called("credit_gateway_order").length, 2, "both go to SQL; SQL credits once");
});

Deno.test("webhook (cashfree): a non-whole amount is never credited; it is alerted as AMOUNT_MISMATCH (200)", async () => {
  const { post, db } = cfSetup();
  const r = await post(cfEvent(499.5));
  assertEquals(r.status, 200);
  assertEquals(r.body, { status: "refused", code: "AMOUNT_MISMATCH", ok: true });
  assertEquals(db.called("credit_gateway_order").length, 0);
  assertEquals(db.called("gateway_amount_alert")[0].args, {
    p_gateway_order_id: "0e000000-0000-4000-8000-000000000123",
    p_payment_id: "5114915102",
    p_paid_amount: 499.5,
    p_currency: "INR",
  });
});

Deno.test("webhook (cashfree): failed / dropped payments are ignored", async () => {
  const { post, db } = cfSetup();
  assertEquals((await post({ type: "PAYMENT_FAILED_WEBHOOK", data: {} })).body, { status: "ignored", ok: true });
  assertEquals((await post(cfEvent(499, { payment_status: "USER_DROPPED" }))).body, { status: "ignored", ok: true });
  assertEquals(db.calls.length, 0);
});

Deno.test("webhook (cashfree): signed but invalid (non-INR, non-positive / missing amount) is alerted and refused with 200", async () => {
  const lines: string[] = [];
  const prev = setLogSink((_l, line) => lines.push(line));
  try {
    for (const [cur, amt, paid] of [["USD", 499, 499], [undefined, 499, 499], ["INR", 0, 0], ["INR", -5, -5], ["INR", "499", null]] as const) {
      const { post, db } = cfSetup();
      const e = cfEvent(amt);
      if (cur === undefined) delete (e.data.order as Record<string, unknown>).order_currency;
      else e.data.order.order_currency = cur;
      const r = await post(e);
      assertEquals(r.status, 200, `${String(cur)} ${String(amt)}`);
      assertEquals(r.body, { status: "refused", code: "AMOUNT_MISMATCH", ok: true });
      assertEquals(db.called("credit_gateway_order").length, 0);
      assertEquals(db.called("gateway_amount_alert")[0].args, {
        p_gateway_order_id: "0e000000-0000-4000-8000-000000000123",
        p_payment_id: "5114915102",
        p_paid_amount: paid,
        p_currency: cur ?? null,
      });
    }
  } finally {
    setLogSink(prev);
  }
  const logged = lines.filter((l) => l.includes("webhook_invalid_payment"));
  assertEquals(logged.length, 5, "logged every time");
  for (const l of logged) {
    const o = JSON.parse(l);
    assertEquals(Object.keys(o).sort(), ["currency", "event", "gateway_order_id", "level", "payment_id"].sort(), l);
  }
});

Deno.test("webhook (cashfree): an invalid payment for an unknown order is still 200 refused", async () => {
  const db = new FakeDb({ gateway_amount_alert: () => ({ ok: false, code: "NOT_FOUND" }) });
  const deps = makeDeps(db, new FakeAuth(), CF_ENV, NOW);
  const raw = rawBody({ ...cfEvent(), data: { ...cfEvent().data, order: { ...cfEvent().data.order, order_currency: "USD" } } });
  const ts = String(NOW);
  const res = await handle(new Request("http://edge.local/functions/v1/gateway-webhook", {
    method: "POST", body: new Uint8Array(raw), headers: { "x-webhook-timestamp": ts, "x-webhook-signature": await cfSign(ts, raw) },
  }), deps);
  assertEquals(res.status, 200);
  assertEquals(await bodyOf(res), { status: "refused", code: "NOT_FOUND", ok: true });
});
