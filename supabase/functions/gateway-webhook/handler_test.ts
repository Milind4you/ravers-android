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

function setup(credit: (a: Record<string, unknown>) => unknown = () => ({ ok: true, topup_id: "t", status: "credited", balance: 500 }), env: Record<string, string | undefined> = ENV) {
  const db = new FakeDb({ credit_topup: credit });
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

Deno.test("webhook: good HMAC credits the topup (no JWT needed, no flag check)", async () => {
  const { post, db } = setup();
  const r = await post(EVT);
  assertEquals(r.status, 200);
  assertEquals(r.body, { status: "credited", ok: true });
  assertEquals(db.calls.map((c) => c.name), ["credit_topup"]);
  assertEquals(db.calls[0].args, { p_gateway_order_id: "dummy_order_abc", p_gateway_payment_id: "dummy_pay_1", p_amount: 500 });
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

Deno.test("webhook: replay is idempotent (already_credited passes through)", async () => {
  let n = 0;
  const { post } = setup(() => ({ ok: true, topup_id: "t", status: n++ === 0 ? "credited" : "already_credited", balance: 500 }));
  assertEquals((await post(EVT)).body, { status: "credited", ok: true });
  assertEquals((await post(EVT)).body, { status: "already_credited", ok: true });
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

Deno.test("webhook: SQL declines map (TOPUP_INVALID 409, NOT_FOUND 404)", async () => {
  for (const [code, status] of [["TOPUP_INVALID", 409], ["NOT_FOUND", 404]] as const) {
    const { post } = setup(() => ({ ok: false, code }));
    const r = await post(EVT);
    assertEquals(r.status, status);
    assertMatch(r.body, { ok: false, code });
  }
});

Deno.test("webhook: not configured (mode or secret) -> 503", async () => {
  for (const env of [{}, { GATEWAY_MODE: "live", GATEWAY_WEBHOOK_SECRET: SECRET }, { GATEWAY_MODE: "dummy" }, { GATEWAY_MODE: "dummy", GATEWAY_WEBHOOK_SECRET: "" }]) {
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
