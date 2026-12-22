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

// ---------------------------------------------------------------------------------------------
// POST /check: the server asks Cashfree itself about unpaid orders (the database job calls it)

const CHECK_KEY = "fake_check_key_for_tests";

/** What our tiny Cashfree says about an order: its status, or an HTTP error status. */
type CfSays = "PAID" | "PAID_NO_PAYMENT" | "ACTIVE" | "EXPIRED" | "TERMINATED" | number;

/**
 * A refund that is due, and what our tiny Cashfree answers when it is asked for (post) or looked up (get): its
 * refund_status, an HTTP error status, or nothing (the connection breaks).
 */
interface DueRefund {
  sent?: boolean;
  post?: string | number;
  get?: string | number;
}

function checkSetup(
  orders: Record<string, CfSays>,
  handlers: Record<string, (a: Record<string, unknown>) => unknown> = {},
  env: Record<string, string | undefined> = CF_ENV,
  refunds: Record<string, DueRefund> = {},
) {
  const db = new FakeDb({
    claim_gateway_checks: (a) =>
      a.p_key === CHECK_KEY
        ? {
          ok: true,
          orders: Object.keys(orders),
          refunds: Object.entries(refunds).map(([order_id, r]) => ({ order_id, amount: 998, sent: r.sent ?? false })),
        }
        : { ok: false, code: "UNAUTHENTICATED" },
    gateway_check_done: () => ({ ok: true }),
    gateway_refund_result: () => ({ ok: true, replay: false }),
    credit_gateway_order: () => ({ ...PAID, kind: "ticket", balance: undefined }),
    gateway_amount_alert: () => ({ ok: false, code: "AMOUNT_MISMATCH" }),
    ...handlers,
  });
  const deps = makeDeps(db, new FakeAuth(), env, NOW);
  const asked: string[] = [];
  const posted: unknown[] = [];
  let noTimeLimit = 0;
  let running = 0;
  let mostAtOnce = 0;
  deps.fetch = (async (input: string | URL | Request, init?: RequestInit) => {
    const path = new URL(String(input)).pathname;
    asked.push(path);
    if (!(init?.signal instanceof AbortSignal)) noTimeLimit++;
    mostAtOnce = Math.max(mostAtOnce, ++running);
    await new Promise((r) => setTimeout(r, 0));
    running--;
    const [, id, payments] = path.match(/^\/pg\/orders\/([^/]+)(\/payments)?$/) ?? [];
    const says = orders[id];
    const reply = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
    const [, refundOf, refundId] = path.match(/^\/pg\/orders\/([^/]+)\/refunds(?:\/([^/]+))?$/) ?? [];
    if (refundOf) {
      if (init?.method === "POST") posted.push([refundOf, JSON.parse(String(init.body))]);
      const answer = init?.method === "POST" ? refunds[refundOf].post : refundId && refunds[refundOf].get;
      if (answer === undefined) throw new TypeError("connection reset");
      return typeof answer === "number" ? reply(answer, {}) : reply(200, { refund_status: answer });
    }
    if (typeof says === "number") return reply(says, {});
    if (payments) return reply(200, says === "PAID" ? [{ cf_payment_id: `pay_${id}`, payment_status: "SUCCESS", payment_group: "upi" }] : []);
    return reply(200, { order_status: says === "PAID_NO_PAYMENT" ? "PAID" : says, order_amount: 998, order_currency: "INR" });
  }) as typeof fetch;
  const check = async (key: string | null = CHECK_KEY, method = "POST") => {
    const res = await handle(
      new Request("http://edge.local/functions/v1/gateway-webhook/check", { method, headers: key === null ? {} : { "x-check-key": key } }),
      deps,
    );
    return { status: res.status, body: await bodyOf(res) };
  };
  const doneIds = () => db.called("gateway_check_done").map((c) => c.args.p_gateway_order_id);
  const results = () => Object.fromEntries(db.called("gateway_refund_result").map((c) => [c.args.p_gateway_order_id, c.args.p_status]).sort());
  return { db, check, asked, posted, doneIds, results, stats: () => ({ noTimeLimit, mostAtOnce }) };
}

Deno.test("check: a payment nobody told us about is credited like a webhook, then marked checked", async () => {
  const { db, check, doneIds } = checkSetup({ missed: "PAID" });
  const r = await check();
  assertEquals(r.status, 200, JSON.stringify(r.body));
  assertEquals(r.body, { checked: 1, paid: 1, refunded: 0, errors: 0, ok: true });
  assertEquals(db.called("credit_gateway_order").map((c) => c.args), [
    { p_gateway_order_id: "missed", p_payment_id: "pay_missed", p_amount: 998, p_method: "upi" },
  ]);
  assertEquals(doneIds(), ["missed"]);
});

Deno.test("check: a wrong or missing key is 401; Cashfree is not asked and nothing is credited", async () => {
  for (const key of [null, "", "nope"]) {
    const { db, check, asked } = checkSetup({ missed: "PAID" });
    const r = await check(key);
    assertEquals(r.status, 401, String(key));
    assertMatch(r.body, { ok: false, code: "UNAUTHENTICATED" });
    assertEquals(asked.length, 0);
    assertEquals(db.calls.map((c) => c.name), ["claim_gateway_checks"]);
  }
});

Deno.test("check: unpaid, closed, unknown at Cashfree, or paid with no payment yet: not credited, marked checked", async () => {
  const { db, check, doneIds } = checkSetup({ open: "ACTIVE", late: "EXPIRED", closed: "TERMINATED", unknown: 404, odd: "PAID_NO_PAYMENT" });
  assertEquals((await check()).body, { checked: 5, paid: 0, refunded: 0, errors: 0, ok: true });
  assertEquals(db.called("credit_gateway_order").length, 0);
  assertEquals(doneIds().sort(), ["closed", "late", "odd", "open", "unknown"]);
});

Deno.test("check: one order failing does not stop the others, and is left for the next run", async () => {
  const { check, doneIds } = checkSetup({ a: "PAID", down: 500, b: "PAID", dbdown: "PAID", c: "ACTIVE" }, {
    credit_gateway_order: (a) => {
      if (a.p_gateway_order_id === "dbdown") throw new Error("connection reset");
      return { ...PAID, kind: "ticket", balance: undefined };
    },
  });
  const r = await check();
  assertEquals(r.status, 200);
  assertEquals(r.body, { checked: 3, paid: 2, refunded: 0, errors: 2, ok: true });
  assertEquals(doneIds().sort(), ["a", "b", "c"], "the two that failed are not marked checked");
});

Deno.test("check: a payment the database refuses (wrong amount) is not counted as paid", async () => {
  const { check, doneIds } = checkSetup({ short: "PAID" }, { credit_gateway_order: () => ({ ok: false, code: "AMOUNT_MISMATCH" }) });
  assertEquals((await check()).body, { checked: 1, paid: 0, refunded: 0, errors: 0, ok: true });
  assertEquals(doneIds(), ["short"]);
});

Deno.test("check: every order in a big batch is asked, 10 at a time at most, each call with a time limit", async () => {
  const ids = Array.from({ length: 34 }, (_, i) => `o${i}`);
  const { db, check, doneIds, stats } = checkSetup(Object.fromEntries(ids.map((id) => [id, "PAID" as const])));
  assertEquals((await check()).body, { checked: 34, paid: 34, refunded: 0, errors: 0, ok: true });
  assertEquals(doneIds().length, 34);
  assertEquals(stats(), { noTimeLimit: 0, mostAtOnce: 10 });
  assertEquals(db.called("claim_gateway_checks")[0].args, { p_key: CHECK_KEY, p_limit: 50 });
});

Deno.test("check: nothing due is 200 and asks nobody", async () => {
  const { check, asked } = checkSetup({});
  assertEquals((await check()).body, { checked: 0, paid: 0, refunded: 0, errors: 0, ok: true });
  assertEquals(asked.length, 0);
});

Deno.test("check: payments off or in dummy mode -> 503, no order taken; GET -> 405", async () => {
  for (const env of [{}, ENV, { ...CF_ENV, CASHFREE_SECRET_KEY: undefined }]) {
    const { db, check } = checkSetup({ missed: "PAID" }, {}, env);
    assertEquals((await check()).status, 503, JSON.stringify(env));
    assertEquals(db.calls.length, 0);
  }
  assertEquals((await checkSetup({}).check(CHECK_KEY, "GET")).status, 405);
});

Deno.test("check: the key is never logged", async () => {
  const lines: string[] = [];
  const prev = setLogSink((_l, line) => lines.push(line));
  try {
    await checkSetup({ a: "PAID", down: 500 }).check();
    await checkSetup({ a: "PAID" }).check("a_wrong_key_for_tests");
  } finally {
    setLogSink(prev);
  }
  assertEquals(lines.some((l) => l.includes("gateway_check_failed") && l.includes("down")), true, "a failed check is logged with its order");
  for (const l of lines) assertEquals(l.includes("key_for_tests"), false, l);
});

// ---------------------------------------------------------------------------------------------
// POST /check: payments that bought nothing go back to the bank

Deno.test("check: an extra payment is sent back in full, and Cashfree's answer is written down", async () => {
  const { check, posted, results } = checkSetup({}, {}, CF_ENV, { twice: { post: "PENDING" } });
  const r = await check();
  assertEquals(r.status, 200, JSON.stringify(r.body));
  assertEquals(r.body, { checked: 0, paid: 0, refunded: 0, errors: 0, ok: true }, "on its way is not back yet");
  assertEquals(posted, [["twice", { refund_amount: 998, refund_id: "refundtwice", refund_note: "Extra payment returned", refund_speed: "STANDARD" }]]);
  assertEquals(results(), { twice: "pending" });
});

Deno.test("check: a refund Cashfree already took on is only asked about", async () => {
  const { check, posted, results } = checkSetup({}, {}, CF_ENV, { twice: { sent: true, get: "SUCCESS" } });
  assertEquals((await check()).body, { checked: 0, paid: 0, refunded: 1, errors: 0, ok: true });
  assertEquals(posted, [], "never asked for a second time");
  assertEquals(results(), { twice: "done" });
});

Deno.test("check: a refund Cashfree stops or turns down is written down for a person", async () => {
  const { check, results } = checkSetup({}, {}, CF_ENV, { stopped: { sent: true, get: "CANCELLED" }, no: { post: 400, get: 404 }, gone: { sent: true, get: 404 } });
  assertEquals((await check()).body, { checked: 0, paid: 0, refunded: 0, errors: 0, ok: true });
  assertEquals(results(), { gone: "refused", no: "refused", stopped: "cancelled" });
});

Deno.test("check: a refund with no answer is left for the next run and does not stop the others", async () => {
  const { check, results, doneIds } = checkSetup({ a: "PAID", b: "ACTIVE" }, {
    gateway_refund_result: (a) => {
      if (a.p_gateway_order_id === "dbdown") throw new Error("connection reset");
      return a.p_gateway_order_id === "dbno" ? { ok: false, code: "NOT_FOUND" } : { ok: true, replay: false };
    },
  }, CF_ENV, { silent: {}, busy: { post: 429 }, down: { post: 500 }, lost: { sent: true }, dbdown: { post: "SUCCESS" }, dbno: { post: "SUCCESS" }, fine: { post: "SUCCESS" } });
  const r = await check();
  assertEquals(r.status, 200);
  assertEquals(r.body, { checked: 2, paid: 1, refunded: 1, errors: 6, ok: true });
  assertEquals(results(), { dbdown: "done", dbno: "done", fine: "done" }, "nothing is written down for the silent ones");
  assertEquals(doneIds().sort(), ["a", "b"]);
});

Deno.test("check: orders and refunds together are still asked 10 at a time, each call with a time limit", async () => {
  const orders = Object.fromEntries(Array.from({ length: 12 }, (_, i) => [`o${i}`, i === 0 ? 500 : "PAID" as const]));
  const refunds = Object.fromEntries(Array.from({ length: 25 }, (_, i) => [`r${i}`, { post: i === 0 ? 500 : "SUCCESS" }]));
  const { check, stats } = checkSetup(orders, {}, CF_ENV, refunds);
  assertEquals((await check()).body, { checked: 11, paid: 11, refunded: 24, errors: 2, ok: true }, "a failure does not end the queue");
  assertEquals(stats(), { noTimeLimit: 0, mostAtOnce: 10 });
});

Deno.test("check: a database without refunds (before 202612200034, or after its undo) still works", async () => {
  const { check } = checkSetup({ a: "PAID" }, { claim_gateway_checks: () => ({ ok: true, orders: ["a"] }) });
  assertEquals((await check()).body, { checked: 1, paid: 1, refunded: 0, errors: 0, ok: true });
});

Deno.test("check: a wrong key sends nothing back", async () => {
  const { check, asked, results } = checkSetup({}, {}, CF_ENV, { twice: { post: "PENDING" } });
  assertEquals((await check("nope")).status, 401);
  assertEquals([asked, results()], [[], {}]);
});

Deno.test("check: every refund step is logged with its order and answer", async () => {
  const lines: string[] = [];
  const prev = setLogSink((_l, line) => lines.push(line));
  try {
    await checkSetup({}, {}, CF_ENV, { fine: { post: "PENDING" }, no: { post: 422, get: 404 }, down: { post: 500 } }).check();
  } finally {
    setLogSink(prev);
  }
  const has = (...words: string[]) => lines.some((l) => words.every((w) => l.includes(w)));
  assertEquals(has("gateway_refund", "fine", "pending"), true, "sent");
  assertEquals(has("gateway_refund", "no", "refused", "422"), true, "turned down, with Cashfree's status");
  assertEquals(has("gateway_check_failed", "down"), true, "no answer");
  for (const l of lines) assertEquals(l.includes("key_for_tests") || l.includes(CF_SECRET), false, l);
});
