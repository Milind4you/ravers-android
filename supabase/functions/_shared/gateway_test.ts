// deno test _shared/gateway_test.ts   (from supabase/functions)
import { DummyGateway, gatewayFromEnv, GatewayPayloadError, hmacSha256Hex, timingSafeEqual } from "./gateway.ts";
import { assert, assertEquals, assertRejects } from "./testing/assert.ts";

Deno.test("gateway: HMAC-SHA256 hex (RFC 4231 test case 2)", async () => {
  assertEquals(
    await hmacSha256Hex("Jefe", new TextEncoder().encode("what do ya want for nothing?")),
    "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
  );
});

Deno.test("gateway: timingSafeEqual", () => {
  assert(timingSafeEqual("abc", "abc"));
  assert(!timingSafeEqual("abc", "abd"));
  assert(!timingSafeEqual("abc", "abcd"));
  assert(!timingSafeEqual("", "a"));
  assert(timingSafeEqual("", ""));
});

Deno.test("gateway: gatewayFromEnv only accepts dummy", () => {
  assertEquals(gatewayFromEnv({ GATEWAY_MODE: "dummy" })?.name, "dummy");
  for (const m of [undefined, "", "Dummy", "razorpay"]) assertEquals(gatewayFromEnv({ GATEWAY_MODE: m }), null, String(m));
});

Deno.test("gateway: dummy createOrder / verifyWebhook / parseWebhook", async () => {
  const g = new DummyGateway("s3cret");
  const o = await g.createOrder("abc", 500, { id: "u", phone: "9999999999" });
  assertEquals(o, { gateway: "dummy", orderId: "dummy_order_abc", checkout: { type: "dummy", order_id: "dummy_order_abc" } });
  let threw = false;
  try {
    await g.createOrder("abc", 1.5);
  } catch {
    threw = true;
  }
  assert(threw, "float amount rejected");
  const raw = new TextEncoder().encode('{"a":1}');
  const sig = await hmacSha256Hex("s3cret", raw);
  assert(await g.verifyWebhook(raw, new Headers({ "x-gateway-signature": sig })));
  assert(!(await g.verifyWebhook(raw, new Headers({}))));
  assert(!(await new DummyGateway(undefined).verifyWebhook(raw, new Headers({ "x-gateway-signature": sig }))));
  assert(!(await new DummyGateway("").verifyWebhook(raw, new Headers({ "x-gateway-signature": "0".repeat(64) }))), "empty secret never verifies");
  assertEquals(g.parseWebhook({ event: "payment.captured", order_id: "o", payment_id: "p", amount: 5 }), {
    event: "payment.captured",
    orderId: "o",
    paymentId: "p",
    amount: 5,
  });
  assert((await assertRejects(() => g.fetchOrder("dummy_order_abc"))).name === "GatewayOrderNotFoundError");
  assertEquals(g.parseWebhook({ event: "refund.created" }), { event: "ignored" });
  for (const b of [null, [], {}, { event: "payment.captured", order_id: "o", payment_id: "p", amount: 2 ** 53 }]) {
    let e: unknown = null;
    try {
      g.parseWebhook(b);
    } catch (x) {
      e = x;
    }
    assert(e instanceof GatewayPayloadError, JSON.stringify(b));
  }
});

Deno.test("gateway: dummy orderIdFor / resumeOrder / parseWebhook method", async () => {
  const g = new DummyGateway("s");
  const o = await g.createOrder("ref-1", 10, { id: "u", phone: "" });
  assertEquals(o.orderId, g.orderIdFor("ref-1"));
  assertEquals(await g.resumeOrder(o.orderId, 10, { id: "u", phone: "" }), {
    state: "open",
    order: { gateway: "dummy", orderId: o.orderId, checkout: { type: "dummy", order_id: o.orderId } },
  });
  const evt = { event: "payment.captured", order_id: "dummy_order_x", payment_id: "p1", amount: 5 };
  assertEquals(g.parseWebhook(evt), { event: "payment.captured", orderId: "dummy_order_x", paymentId: "p1", amount: 5 });
  assertEquals(g.parseWebhook({ ...evt, method: "card" }), { event: "payment.captured", orderId: "dummy_order_x", paymentId: "p1", amount: 5, method: "card" });
  let threw = false;
  try {
    g.parseWebhook({ ...evt, method: "cash" });
  } catch (e) {
    threw = e instanceof GatewayPayloadError;
  }
  assert(threw, "unknown method");
});

Deno.test("gateway: dummy resumeOrder lookup-only still resumes (no state to lose)", async () => {
  const g = new DummyGateway("s");
  const r = await g.resumeOrder("dummy_order_x", 10, { id: "u", phone: "" }, { createIfMissing: false });
  assertEquals(r.state, "open");
});

Deno.test("gateway: the dummy gateway holds no money, so it refunds nothing", async () => {
  const g = new DummyGateway("secret");
  for (const ask of [() => g.refundOrder("dummy_order_1", 998), () => g.fetchRefund("dummy_order_1")]) {
    assertEquals((await assertRejects(ask)).message, "the dummy gateway has no refunds");
  }
});
