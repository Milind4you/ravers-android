// deno test _shared/cashfree_test.ts   (from supabase/functions). Fake keys and a mocked fetch only.
import {
  CASHFREE_API_VERSION,
  CashfreeGateway,
  GatewayOrderNotFoundError,
  GatewayRequestError,
  methodFromPaymentGroup,
} from "./cashfree.ts";
import { gatewayFromEnv, GatewayPayloadError } from "./gateway.ts";
import { assert, assertEquals, assertRejects } from "./testing/assert.ts";

const NOW = 1_800_000_000_000;
const SECRET = "fake_secret_key_for_tests";
const NOTIFY = "https://proj.example.test/functions/v1/gateway-webhook";

interface Call {
  url: string;
  init: RequestInit;
}

function mockFetch(replies: Array<{ status?: number; body?: unknown }>) {
  const calls: Call[] = [];
  const fn = ((input: string | URL | Request, init?: RequestInit) => {
    calls.push({ url: String(input), init: init ?? {} });
    const r = replies.shift() ?? { status: 500 };
    return Promise.resolve(new Response(JSON.stringify(r.body ?? {}), { status: r.status ?? 200 }));
  }) as typeof fetch;
  return { fn, calls };
}

function gw(env: "SANDBOX" | "PRODUCTION", replies: Array<{ status?: number; body?: unknown }> = []) {
  const m = mockFetch(replies);
  const g = new CashfreeGateway({
    appId: "fake_app_id",
    secretKey: SECRET,
    environment: env,
    notifyUrl: NOTIFY,
    fetch: m.fn,
    now: () => NOW,
  });
  return { g, calls: m.calls };
}

async function sign(timestamp: string, raw: string, secret = SECRET): Promise<string> {
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(timestamp + raw)));
  return btoa(String.fromCharCode(...sig));
}

const successBody = (over: Record<string, unknown> = {}) => ({
  data: {
    order: { order_id: "ord-1", order_amount: 500, order_currency: "INR", order_tags: null },
    payment: {
      cf_payment_id: "1453995084705707520", // Cashfree sends ids as strings
      payment_status: "SUCCESS",
      payment_amount: 501.8,
      payment_group: "upi",
      ...over,
    },
    customer_details: { customer_id: "u1", customer_phone: "9999999999" },
  },
  event_time: "2026-09-17T11:47:29+05:30",
  type: "PAYMENT_SUCCESS_WEBHOOK",
});

Deno.test("cashfree: createOrder request goes to the right host with headers and body", async () => {
  for (const [env, host] of [["SANDBOX", "https://sandbox.cashfree.com/pg"], ["PRODUCTION", "https://api.cashfree.com/pg"]] as const) {
    const { g, calls } = gw(env, [{ body: { payment_session_id: "session_abc", order_id: "ord-1", order_status: "ACTIVE" } }]);
    const o = await g.createOrder("ord-1", 500, { id: "user-1", phone: "9999999999", email: "a@b.test" });
    assertEquals(calls.length, 1);
    assertEquals(calls[0].url, `${host}/orders`);
    assertEquals(calls[0].init.method, "POST");
    const h = calls[0].init.headers as Record<string, string>;
    assertEquals(h["x-api-version"], CASHFREE_API_VERSION);
    assertEquals(h["x-client-id"], "fake_app_id");
    assertEquals(h["x-client-secret"], SECRET);
    assertEquals(h["content-type"], "application/json");
    assertEquals(JSON.parse(calls[0].init.body as string), {
      order_id: "ord-1",
      order_amount: 500,
      order_currency: "INR",
      customer_details: { customer_id: "user-1", customer_phone: "9999999999", customer_email: "a@b.test" },
      order_meta: { notify_url: NOTIFY },
      order_expiry_time: new Date(NOW + 30 * 60 * 1000).toISOString(),
    });
    assertEquals(o, {
      gateway: "cashfree",
      orderId: "ord-1",
      checkout: { type: "cashfree", payment_session_id: "session_abc", order_id: "ord-1", environment: env },
    });
  }
});

Deno.test("cashfree: createOrder omits a missing email and rejects bad input / bad replies", async () => {
  const { g, calls } = gw("SANDBOX", [{ body: { payment_session_id: "s" } }, { status: 422, body: { message: "secret" } }, { body: {} }]);
  await g.createOrder("o1", 10, { id: "u", phone: "9999999999" });
  assert(!("customer_email" in JSON.parse(calls[0].init.body as string).customer_details));
  const e = await assertRejects(() => g.createOrder("o2", 10, { id: "u", phone: "9999999999" }));
  assert(e instanceof GatewayRequestError && e.status === 422 && !e.message.includes("secret"));
  await assertRejects(() => g.createOrder("o3", 10, { id: "u", phone: "9999999999" }), "no session id");
  await assertRejects(() => g.createOrder("bad id!", 10, { id: "u", phone: "1" }), "bad ref");
  await assertRejects(() => g.createOrder("o4", 0, { id: "u", phone: "1" }), "zero amount");
  assertEquals(calls.length, 3, "invalid input never reaches the network");
});

Deno.test("cashfree: webhook signature valid / tampered / stale / malformed", async () => {
  const { g } = gw("SANDBOX");
  const raw = JSON.stringify(successBody());
  const ts = String(NOW);
  const bytes = new TextEncoder().encode(raw);
  const hdr = async (t: string, body = raw) => new Headers({ "x-webhook-timestamp": t, "x-webhook-signature": await sign(t, body) });
  assert(await g.verifyWebhook(bytes, await hdr(ts)), "valid");
  assert(await g.verifyWebhook(bytes, await hdr(String(NOW - 4 * 60 * 1000))), "4 min old still ok");
  assert(!(await g.verifyWebhook(new TextEncoder().encode(raw.replace("500", "5")), await hdr(ts))), "tampered body");
  assert(!(await g.verifyWebhook(bytes, new Headers({ "x-webhook-timestamp": ts, "x-webhook-signature": await sign(ts, raw, "other_key") }))), "wrong key");
  assert(!(await g.verifyWebhook(bytes, await hdr(String(NOW - 6 * 60 * 1000)))), "stale timestamp, correctly signed");
  assert(!(await g.verifyWebhook(bytes, await hdr(String(NOW + 6 * 60 * 1000)))), "future timestamp");
  assert(!(await g.verifyWebhook(bytes, new Headers())), "no headers");
  assert(!(await g.verifyWebhook(bytes, new Headers({ "x-webhook-timestamp": ts }))), "no signature");
  assert(!(await g.verifyWebhook(bytes, new Headers({ "x-webhook-timestamp": "abc", "x-webhook-signature": await sign("abc", raw) }))), "non-numeric timestamp");
});

Deno.test("cashfree: parseWebhook handles PAYMENT_SUCCESS_WEBHOOK and ignores the rest", () => {
  const { g } = gw("SANDBOX");
  assertEquals(g.parseWebhook(successBody()), {
    event: "payment.captured",
    orderId: "ord-1",
    paymentId: "1453995084705707520",
    amount: 500,
    method: "upi",
  });
  assertEquals(g.parseWebhook(successBody({ cf_payment_id: "pay_9", payment_group: "net_banking" })), {
    event: "payment.captured",
    orderId: "ord-1",
    paymentId: "pay_9",
    amount: 500,
    method: "netbanking",
  });
  assertEquals(g.parseWebhook({ type: "PAYMENT_FAILED_WEBHOOK", data: {} }), { event: "ignored" });
  assertEquals(g.parseWebhook({ type: "PAYMENT_USER_DROPPED_WEBHOOK", data: {} }), { event: "ignored" });
  assertEquals(g.parseWebhook(successBody({ payment_status: "FAILED" })), { event: "ignored" });
  for (const b of [null, [], {}, { type: "PAYMENT_SUCCESS_WEBHOOK" }, { type: "PAYMENT_SUCCESS_WEBHOOK", data: { order: {}, payment: { payment_status: "SUCCESS" } } }]) {
    let e: unknown = null;
    try {
      g.parseWebhook(b);
    } catch (x) {
      e = x;
    }
    assert(e instanceof GatewayPayloadError, JSON.stringify(b));
  }
});

Deno.test("cashfree: fetchOrder maps status, paymentId and method", async () => {
  const paid = gw("SANDBOX", [
    { body: { order_id: "ord-1", order_status: "PAID", order_amount: 500, order_currency: "INR" } },
    {
      body: [
        { cf_payment_id: 1, payment_status: "FAILED", payment_group: "upi" },
        { cf_payment_id: 2, payment_status: "SUCCESS", payment_group: "credit_card" },
      ],
    },
  ]);
  assertEquals(await paid.g.fetchOrder("ord-1"), { status: "PAID", amount: 500, paymentId: "2", method: "card" });
  assertEquals(paid.calls.map((c) => c.url), [
    "https://sandbox.cashfree.com/pg/orders/ord-1",
    "https://sandbox.cashfree.com/pg/orders/ord-1/payments",
  ]);
  assertEquals(paid.calls[0].init.method, "GET");
  for (const [cf, ours] of [["ACTIVE", "ACTIVE"], ["EXPIRED", "EXPIRED"], ["TERMINATED", "TERMINATED"], ["TERMINATION_REQUESTED", "TERMINATED"]]) {
    const { g, calls } = gw("PRODUCTION", [{ body: { order_status: cf, order_amount: 20, order_currency: "INR" } }]);
    assertEquals(await g.fetchOrder("o"), { status: ours as "ACTIVE", amount: 20 }, cf);
    assertEquals(calls.length, 1, "no payments call unless PAID");
  }
});

Deno.test("cashfree: fetchOrder 404 means order not found; other errors are request errors", async () => {
  const { g } = gw("SANDBOX", [{ status: 404, body: { code: "order_not_found" } }, { status: 500 }]);
  assert((await assertRejects(() => g.fetchOrder("nope"))) instanceof GatewayOrderNotFoundError);
  assert((await assertRejects(() => g.fetchOrder("nope"))) instanceof GatewayRequestError);
});

Deno.test("cashfree: payment group maps onto upi | card | netbanking | wallet", () => {
  const cases: Array<[unknown, string]> = [
    ["upi", "upi"],
    ["credit_card", "card"],
    ["debit_card", "card"],
    ["prepaid_card", "card"],
    ["net_banking", "netbanking"],
    ["wallet", "wallet"],
    ["paylater", "wallet"],
    ["emi", "wallet"],
    ["cardless_emi", "wallet"],
    ["bank_transfer", "wallet"],
    ["something_new", "wallet"],
    [undefined, "wallet"],
    [42, "wallet"],
  ];
  for (const [g, m] of cases) assertEquals(methodFromPaymentGroup(g), m, String(g));
});

Deno.test("cashfree: gatewayFromEnv picks sandbox / production and needs credentials", () => {
  const base = { CASHFREE_APP_ID: "id", CASHFREE_SECRET_KEY: "key", SUPABASE_URL: "https://proj.example.test/" };
  assertEquals(gatewayFromEnv({ ...base, GATEWAY_MODE: "cashfree_sandbox" })?.name, "cashfree");
  assertEquals(gatewayFromEnv({ ...base, GATEWAY_MODE: "cashfree_production" })?.name, "cashfree");
  assertEquals(gatewayFromEnv({ ...base, GATEWAY_MODE: "cashfree_live" }), null);
  for (const missing of ["CASHFREE_APP_ID", "CASHFREE_SECRET_KEY", "SUPABASE_URL"]) {
    assertEquals(gatewayFromEnv({ ...base, GATEWAY_MODE: "cashfree_sandbox", [missing]: "" }), null, missing);
  }
});

Deno.test("cashfree: only the order GET maps 404 to not-found; a 404 on /payments is a request error", async () => {
  const { g } = gw("SANDBOX", [{ body: { order_id: "o", order_status: "PAID", order_amount: 5, order_currency: "INR" } }, { status: 404 }]);
  const e = await assertRejects(() => g.fetchOrder("o"));
  assert(e instanceof GatewayRequestError && !(e instanceof GatewayOrderNotFoundError), e.name);
  const post = gw("SANDBOX", [{ status: 404 }]);
  const e2 = await assertRejects(() => post.g.createOrder("o", 5, { id: "u", phone: "9999999999" }));
  assert(e2 instanceof GatewayRequestError, "a 404 on POST /orders is a request error");
});

Deno.test("cashfree: PAID with no successful payment has no payment id; a non-INR order is refused", async () => {
  const { g } = gw("SANDBOX", [
    { body: { order_status: "PAID", order_amount: 5, order_currency: "INR" } },
    { body: [{ cf_payment_id: 1, payment_status: "PENDING", payment_group: "upi" }] },
    { body: { order_status: "ACTIVE", order_amount: 5, order_currency: "USD" } },
  ]);
  assertEquals(await g.fetchOrder("o"), { status: "PAID", amount: 5, paymentId: undefined, method: undefined });
  assert((await assertRejects(() => g.fetchOrder("o"))) instanceof GatewayRequestError, "USD order");
});

Deno.test("cashfree: a signed success with a non-INR order or a bad amount is an identifiable invalid payment", () => {
  const { g } = gw("SANDBOX");
  const ids = { orderId: "ord-1", paymentId: "1453995084705707520" };
  for (const [cur, amt, want] of [
    ["USD", 500, { amount: 500, currency: "USD" }],
    [undefined, 500, { amount: 500, currency: null }],
    [1, 500, { amount: 500, currency: null }],
    ["INR", 0, { amount: 0, currency: "INR" }],
    ["INR", -1, { amount: -1, currency: "INR" }],
    ["INR", "500", { amount: null, currency: "INR" }],
    ["INR", null, { amount: null, currency: "INR" }],
  ] as const) {
    const b = successBody();
    (b.data.order as Record<string, unknown>).order_currency = cur;
    (b.data.order as Record<string, unknown>).order_amount = amt;
    assertEquals(g.parseWebhook(b), { event: "invalid", ...ids, ...want }, `${String(cur)} ${String(amt)}`);
  }
});

Deno.test("cashfree: orderIdFor is the reference itself", () => {
  const { g } = gw("SANDBOX");
  assertEquals(g.orderIdFor("0e000000-0000-4000-8000-000000000001"), "0e000000-0000-4000-8000-000000000001");
});

Deno.test("cashfree: resumeOrder recovers the session, re-creates a missing order, reports paid / closed", async () => {
  const customer = { id: "u", phone: "9999999999" };
  // ACTIVE: the stored order's payment_session_id
  let m = gw("SANDBOX", [{ body: { order_id: "ord-9", order_status: "ACTIVE", order_amount: 500, order_currency: "INR", payment_session_id: "sess_9" } }]);
  assertEquals(await m.g.resumeOrder("ord-9", 500, customer), {
    state: "open",
    order: { gateway: "cashfree", orderId: "ord-9", checkout: { type: "cashfree", payment_session_id: "sess_9", order_id: "ord-9", environment: "SANDBOX" } },
  });
  assertEquals(m.calls.map((c) => `${c.init.method} ${c.url}`), ["GET https://sandbox.cashfree.com/pg/orders/ord-9"]);
  // 404: POST again with the same order_id
  m = gw("PRODUCTION", [{ status: 404 }, { body: { order_id: "ord-9", payment_session_id: "sess_new" } }]);
  const r = await m.g.resumeOrder("ord-9", 500, customer);
  assertEquals(r.state === "open" ? r.order.checkout : null, { type: "cashfree", payment_session_id: "sess_new", order_id: "ord-9", environment: "PRODUCTION" });
  assertEquals(m.calls.map((c) => `${c.init.method} ${c.url}`), ["GET https://api.cashfree.com/pg/orders/ord-9", "POST https://api.cashfree.com/pg/orders"]);
  assertEquals(JSON.parse(m.calls[1].init.body as string).order_id, "ord-9");
  // PAID / EXPIRED / TERMINATED
  for (const [cf, state] of [["PAID", "paid"], ["EXPIRED", "closed"], ["TERMINATED", "closed"], ["TERMINATION_REQUESTED", "closed"]]) {
    m = gw("SANDBOX", [{ body: { order_status: cf, order_amount: 500, order_currency: "INR", payment_session_id: "s" } }]);
    assertEquals(await m.g.resumeOrder("ord-9", 500, customer), { state } as never, cf);
    assertEquals(m.calls.length, 1, cf);
  }
  // an ACTIVE order for another amount cannot be reused; ACTIVE without a session is an error
  m = gw("SANDBOX", [{ body: { order_status: "ACTIVE", order_amount: 499, order_currency: "INR", payment_session_id: "s" } }]);
  assertEquals(await m.g.resumeOrder("ord-9", 500, customer), { state: "closed" });
  m = gw("SANDBOX", [{ body: { order_status: "ACTIVE", order_amount: 500, order_currency: "INR" } }, { status: 500 }]);
  assert((await assertRejects(() => m.g.resumeOrder("ord-9", 500, customer))) instanceof GatewayRequestError);
  assert((await assertRejects(() => m.g.resumeOrder("ord-9", 500, customer))) instanceof GatewayRequestError, "5xx");
});

Deno.test("cashfree: getOrder requires order_currency INR (missing counts as not INR)", async () => {
  for (const cur of [undefined, "USD", null]) {
    const body: Record<string, unknown> = { order_status: "ACTIVE", order_amount: 5, payment_session_id: "s" };
    if (cur !== undefined) body.order_currency = cur;
    const { g } = gw("SANDBOX", [{ body }, { body }]);
    assert((await assertRejects(() => g.fetchOrder("o"))) instanceof GatewayRequestError, `fetch ${String(cur)}`);
    assert((await assertRejects(() => g.resumeOrder("o", 5, { id: "u", phone: "9999999999" }))) instanceof GatewayRequestError, `resume ${String(cur)}`);
  }
});

Deno.test("cashfree: resumeOrder lookup-only reports a missing order without creating it", async () => {
  const { g, calls } = gw("SANDBOX", [{ status: 404 }]);
  assertEquals(await g.resumeOrder("ord-9", 500, { id: "u", phone: "9999999999" }, { createIfMissing: false }), { state: "missing" });
  assertEquals(calls.map((c) => c.init.method), ["GET"]);
});

Deno.test("cashfree: resumeOrder re-create that hits 'order already exists' (409) resumes the live order", async () => {
  const { g, calls } = gw("SANDBOX", [
    { status: 404 },
    { status: 409, body: { code: "order_already_exists" } },
    { body: { order_status: "ACTIVE", order_amount: 500, order_currency: "INR", payment_session_id: "sess_live" } },
  ]);
  const r = await g.resumeOrder("ord-9", 500, { id: "u", phone: "9999999999" });
  assertEquals(r.state === "open" ? r.order.checkout : null, { type: "cashfree", payment_session_id: "sess_live", order_id: "ord-9", environment: "SANDBOX" });
  assertEquals(calls.map((c) => c.init.method), ["GET", "POST", "GET"]);
});

// ---------------------------------------------------------------------------------------------
// Refunds

const OID = "0b9d2c1e-7f3a-4c55-9d1e-2a6b7c8d9e0f"; // our order ids are uuids
const RID = "refund0b9d2c1e7f3a4c559d1e2a6b7c8d9e0f";
const refund = (status: unknown) => ({ body: { refund_id: RID, order_id: OID, refund_amount: 998, refund_status: status } });
const refused = (status: number) => ({ status, body: { message: "secret", type: "invalid_request_error" } });

Deno.test("cashfree: refundOrder asks for the whole amount under one fixed refund id", async () => {
  for (const [env, host] of [["SANDBOX", "https://sandbox.cashfree.com/pg"], ["PRODUCTION", "https://api.cashfree.com/pg"]] as const) {
    const { g, calls } = gw(env, [refund("PENDING"), refund("PENDING")]);
    assertEquals(await g.refundOrder(OID, 998), "pending");
    assertEquals(calls[0].url, `${host}/orders/${OID}/refunds`);
    assertEquals(calls[0].init.method, "POST");
    assertEquals((calls[0].init.headers as Record<string, string>)["x-client-secret"], SECRET);
    assertEquals(JSON.parse(calls[0].init.body as string), {
      refund_amount: 998,
      refund_id: RID,
      refund_note: "Extra payment returned",
      refund_speed: "STANDARD",
    });
    await g.refundOrder(OID, 998);
    assertEquals(calls[1].init.body, calls[0].init.body, "asking again is the same request, so Cashfree sees one refund");
  }
});

Deno.test("cashfree: fetchRefund only looks the refund up", async () => {
  const { g, calls } = gw("SANDBOX", [refund("SUCCESS")]);
  assertEquals(await g.fetchRefund(OID), "done");
  assertEquals(calls.map((c) => [c.init.method, c.url]), [["GET", `https://sandbox.cashfree.com/pg/orders/${OID}/refunds/${RID}`]]);
});

Deno.test("cashfree: only SUCCESS means the money is back; an answer without a status is no answer", async () => {
  for (const [status, want] of [
    ["SUCCESS", "done"],
    ["PENDING", "pending"],
    ["PENDING_APPROVAL", "pending"],
    ["ONHOLD", "pending"],
    ["SOMETHING_NEW", "pending"],
    ["CANCELLED", "cancelled"],
    ["REJECTED", "cancelled"],
    ["FAILED", "cancelled"],
  ] as const) {
    assertEquals(await gw("SANDBOX", [refund(status)]).g.refundOrder(OID, 998), want, status);
    assertEquals(await gw("SANDBOX", [refund(status)]).g.fetchRefund(OID), want, status);
    // Cashfree's own example answers with a list of one
    assertEquals(await gw("SANDBOX", [{ body: [refund(status).body] }]).g.refundOrder(OID, 998), want, `[${status}]`);
  }
  for (const body of [{}, [], null, "ok", { refund_status: null }, { refund_status: 1 }]) {
    const e = await assertRejects(() => gw("SANDBOX", [{ body }]).g.refundOrder(OID, 998), JSON.stringify(body));
    assert(e instanceof GatewayRequestError && !e.refused, "tried again");
  }
});

Deno.test("cashfree: a refund made before (its answer got lost) is found, however Cashfree turns the second one down", async () => {
  for (const status of [409, 400, 422]) {
    const { g, calls } = gw("SANDBOX", [refused(status), refund("SUCCESS")]);
    assertEquals(await g.refundOrder(OID, 998), "done", String(status));
    assertEquals(calls.map((c) => c.init.method), ["POST", "GET"]);
    assert(calls[1].url.endsWith(`/refunds/${RID}`));
  }
});

Deno.test("cashfree: refused with no refund there is a refusal; when that cannot be seen it is no answer", async () => {
  for (const status of [400, 401, 404, 409, 422]) {
    const e = await assertRejects(() => gw("SANDBOX", [refused(status), refused(404)]).g.refundOrder(OID, 998));
    assert(e instanceof GatewayRequestError && e.refused && e.status === status && !e.message.includes("secret"), String(status));
  }
  const e = await assertRejects(() => gw("SANDBOX", [refused(400), { status: 500 }]).g.refundOrder(OID, 998));
  assert(e instanceof GatewayRequestError && !e.refused && e.status === 500, "the look-up got no answer");
});

Deno.test("cashfree: no answer to a refund (500, 502, 429, no network) is thrown and not looked up", async () => {
  for (const status of [500, 502, 429]) {
    const { g, calls } = gw("SANDBOX", [{ status }]);
    const e = await assertRejects(() => g.refundOrder(OID, 998));
    assert(e instanceof GatewayRequestError && !e.refused, String(status));
    assertEquals(calls.length, 1);
  }
  const down = new CashfreeGateway({
    appId: "a", secretKey: SECRET, environment: "SANDBOX", notifyUrl: NOTIFY,
    fetch: (() => Promise.reject(new TypeError("connection reset"))) as typeof fetch,
  });
  assert((await assertRejects(() => down.refundOrder(OID, 998))) instanceof TypeError);
});

Deno.test("cashfree: a bad order id or amount never reaches Cashfree", async () => {
  const { g, calls } = gw("SANDBOX");
  for (const amount of [0, -1, 1.5, Number.NaN, Number.POSITIVE_INFINITY]) {
    assert((await assertRejects(() => g.refundOrder(OID, amount))) instanceof RangeError, String(amount));
  }
  for (const id of ["", "bad id!", "../orders", `${OID}-1234`]) { // the last one is too long for a refund id
    assert((await assertRejects(() => g.refundOrder(id, 998))) instanceof RangeError, id);
    assert((await assertRejects(() => g.fetchRefund(id))) instanceof RangeError, id);
  }
  assertEquals(calls.length, 0);
});
