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
  const bad = successBody();
  bad.data.order.order_amount = -1;
  let threw = false;
  try {
    g.parseWebhook(bad);
  } catch {
    threw = true;
  }
  assert(threw, "non-positive amount");
});

Deno.test("cashfree: fetchOrder maps status, paymentId and method", async () => {
  const paid = gw("SANDBOX", [
    { body: { order_id: "ord-1", order_status: "PAID", order_amount: 500 } },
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
    const { g, calls } = gw("PRODUCTION", [{ body: { order_status: cf, order_amount: 20 } }]);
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
