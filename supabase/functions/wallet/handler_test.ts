// Unit tests for the wallet function with fake deps.
// deno test --allow-read wallet/handler_test.ts   (from supabase/functions)

import { b64encode } from "../_shared/auth.ts";
import { setLogSink } from "../_shared/http.ts";
import { assert, assertEquals, assertMatch } from "../_shared/testing/assert.ts";
import { TestKey } from "../_shared/testing/crypto.ts";
import { bodyOf, FakeAuth, FakeDb, makeDeps, makeReq, type ReqOpts } from "../_shared/testing/fake.ts";
import { handle } from "./handler.ts";

setLogSink(() => {});

const USER = "11111111-1111-4111-8111-111111111111";
const OTHER = "22222222-2222-4222-8222-222222222222";
const WID = "33333333-3333-4333-8333-333333333333";
const TOPUP = "44444444-4444-4444-8444-444444444444";
const NOW = 1_800_000_000_000;

function setup(handlers: Record<string, (a: Record<string, unknown>) => unknown> = {}, env: Record<string, string | undefined> = { GATEWAY_MODE: "dummy" }) {
  const db = new FakeDb({
    flags_for: () => ({ wallet_enabled: true, staff: [], is_admin: false }),
    ...handlers,
  });
  const auth = new FakeAuth().add("tok-user", USER).add("tok-other", OTHER);
  const deps = makeDeps(db, auth, env, NOW);
  const call = async (method: string, path: string, o: ReqOpts = {}) => {
    const res = await handle(makeReq("wallet", method, path, o), deps);
    return { status: res.status, body: await bodyOf(res) };
  };
  return { db, auth, deps, call };
}

async function keyBody(key: TestKey, user = USER, ts = Math.floor(NOW / 1000), signer?: TestKey) {
  return {
    public_key: key.publicB64,
    platform: "android",
    ts,
    pop_sig: await (signer ?? key).signB64(`RVRKEY1|${user}|${ts}`),
  };
}

// ---------------------------------------------------------------------------------------------
// Routing, auth, flag, body handling

Deno.test("wallet: routes resolve for both /functions/v1/wallet/... and /wallet/... paths", async () => {
  const { call } = setup({ get_wallet: () => ({ ok: true, wallet_id: WID, status: "active", balance: 0, next_expiry: null, lots: [], history: [], server_time_ms: 1 }) });
  for (const short of [false, true]) {
    const r = await call("GET", "/wallet", { short });
    assertEquals(r.status, 200, `short=${short}`);
    assertMatch(r.body, { ok: true, wallet_id: WID, status: "active", balance: 0, lots: [] });
  }
  const r = await call("GET", "/wallet/", {});
  assertEquals(r.status, 200, "trailing slash");
});

Deno.test("wallet: unknown route 404, wrong method 405", async () => {
  const { call, db } = setup();
  let r = await call("GET", "/wallet/nope");
  assertEquals(r.status, 404);
  assertMatch(r.body, { ok: false, code: "NOT_FOUND" });
  r = await call("GET", "/");
  assertEquals(r.status, 404);
  r = await call("DELETE", "/wallet");
  assertEquals(r.status, 405);
  assertMatch(r.body, { ok: false, code: "BAD_REQUEST" });
  r = await call("GET", "/wallet/keys");
  assertEquals(r.status, 405);
  r = await call("POST", "/wallet", { body: {} });
  assertEquals(r.status, 405);
  r = await call("GET", "/wallet/topups/" + TOPUP + "/complete");
  assertEquals(r.status, 405);
  assertEquals(db.calls.length, 0, "no DB work for routing errors");
});

Deno.test("wallet: missing / invalid / malformed JWT -> 401 before any DB call", async () => {
  const { call, db } = setup();
  for (const o of [{ token: null }, { token: "nope" }, { token: null, headers: { authorization: "Basic abc" } }] as ReqOpts[]) {
    const r = await call("GET", "/wallet", o);
    assertEquals(r.status, 401);
    assertMatch(r.body, { ok: false, code: "UNAUTHENTICATED" });
  }
  assertEquals(db.calls.length, 0);
});

Deno.test("wallet: flag off -> 403 WALLET_DISABLED on every route", async () => {
  const key = await TestKey.generate();
  const { call, db } = setup({ flags_for: () => ({ wallet_enabled: false, staff: [], is_admin: false }) });
  const cases: [string, string, unknown][] = [
    ["POST", "/wallet/keys", await keyBody(key)],
    ["GET", "/wallet", undefined],
    ["GET", "/wallet/events", undefined],
    ["POST", "/wallet/topups", { amount: 500 }],
    ["POST", `/wallet/topups/${TOPUP}/complete`, {}],
  ];
  for (const [m, p, b] of cases) {
    const r = await call(m, p, { body: b });
    assertEquals(r.status, 403, `${m} ${p}`);
    assertMatch(r.body, { ok: false, code: "WALLET_DISABLED" });
  }
  assertEquals(db.calls.every((c) => c.name === "flags_for"), true, "only flags_for was called");
  assertEquals(db.called("flags_for")[0].args, { p_user: USER });
});

Deno.test("wallet: body over 8 KB -> 400 (by content-length and by streamed size)", async () => {
  const { call, db } = setup();
  const big = JSON.stringify({ amount: 100, pad: "x".repeat(9000) });
  let r = await call("POST", "/wallet/topups", { body: big });
  assertEquals(r.status, 400);
  assertMatch(r.body, { ok: false, code: "BAD_REQUEST" });
  // Streamed body without content-length.
  const { deps } = setup();
  const stream = new ReadableStream<Uint8Array>({
    start(c) {
      for (let i = 0; i < 10; i++) c.enqueue(new Uint8Array(1000).fill(32));
      c.close();
    },
  });
  const res = await handle(
    new Request("http://edge.local/wallet/wallet/topups", { method: "POST", body: stream, headers: { authorization: "Bearer tok-user" } }),
    deps,
  );
  assertEquals(res.status, 400);
  assertEquals(db.called("create_topup").length, 0);
  // Exactly 8192 bytes is accepted; 8193 is not.
  const ok = setup({ create_topup: () => ({ ok: true, topup_id: TOPUP }) });
  const exact = JSON.stringify({ amount: 100 }).padEnd(8192, " ");
  r = await ok.call("POST", "/wallet/topups", { body: exact });
  assertEquals(r.status, 200, "8192 bytes");
  r = await ok.call("POST", "/wallet/topups", { body: exact + " " });
  assertEquals(r.status, 400, "8193 bytes");
  assertEquals(r.body.message, "Request body too large");
  assertEquals(ok.db.called("create_topup").length, 1);
});

Deno.test("wallet: malformed JSON / non-object body -> 400 BAD_REQUEST", async () => {
  const { call } = setup();
  for (const body of ["{", "[1,2]", "null", "42", "", new Uint8Array([0xff, 0xfe])]) {
    const r = await call("POST", "/wallet/topups", { body });
    assertEquals(r.status, 400, `body ${String(body)}`);
    assertMatch(r.body, { ok: false, code: "BAD_REQUEST" });
  }
});

Deno.test("wallet: unexpected DB errors are 500 INTERNAL without leaking details", async () => {
  const { call } = setup({
    get_wallet: () => {
      throw new Error('relation "wallet.secret" does not exist at character 42');
    },
    open_events: () => ({ ok: false, code: "SOMETHING_NEW" }),
  });
  let r = await call("GET", "/wallet");
  assertEquals(r.status, 500);
  assertEquals(r.body, { ok: false, code: "INTERNAL", message: "Something went wrong" });
  r = await call("GET", "/wallet/events");
  assertEquals(r.status, 500);
  assertMatch(r.body, { code: "INTERNAL" });
});

// ---------------------------------------------------------------------------------------------
// POST /wallet/keys

Deno.test("wallet/keys: registers a valid key with a valid pop", async () => {
  const key = await TestKey.generate();
  const { call, db } = setup({ register_key: () => ({ ok: true, kid: 7, wallet_id: WID }) });
  const r = await call("POST", "/wallet/keys", { body: await keyBody(key) });
  assertEquals(r.status, 200);
  assertEquals(r.body, { kid: 7, wallet_id: WID, server_time_ms: NOW, ok: true });
  const args = db.called("register_key")[0].args;
  assertEquals(args.p_user, USER);
  assertEquals(args.p_platform, "android");
  assert(typeof args.p_public_key === "string" && args.p_public_key.startsWith("\\x04") && args.p_public_key.length === 132);
});

Deno.test("wallet/keys: rejects bad keys, platforms and pops with 400", async () => {
  const key = await TestKey.generate();
  const other = await TestKey.generate();
  const { call, db } = setup({ register_key: () => ({ ok: true, kid: 7, wallet_id: WID }) });
  const nowS = Math.floor(NOW / 1000);
  const offCurve = new Uint8Array(key.publicRaw);
  offCurve[64] ^= 1;
  const bad: [string, unknown][] = [
    ["off-curve key", { ...(await keyBody(key)), public_key: b64encode(offCurve) }],
    ["short key", { ...(await keyBody(key)), public_key: b64encode(key.publicRaw.slice(0, 64)) }],
    ["not base64", { ...(await keyBody(key)), public_key: "!!!" }],
    ["platform", { ...(await keyBody(key)), platform: "windows" }],
    ["stale ts", await keyBody(key, USER, nowS - 301)],
    ["future ts", await keyBody(key, USER, nowS + 301)],
    ["ts float", { ...(await keyBody(key)), ts: nowS + 0.5 }],
    ["pop by another key", await keyBody(key, USER, nowS, other)],
    ["pop for another user", await keyBody(key, OTHER, nowS)],
    ["pop missing", { ...(await keyBody(key)), pop_sig: undefined }],
    ["pop 63 bytes", { ...(await keyBody(key)), pop_sig: b64encode(new Uint8Array(63)) }],
  ];
  for (const [name, body] of bad) {
    const r = await call("POST", "/wallet/keys", { body });
    assertEquals(r.status, 400, name);
    assertMatch(r.body, { ok: false, code: "BAD_REQUEST" }, name);
  }
  assertEquals(db.called("register_key").length, 0);
  // Window edges are inclusive.
  for (const ts of [nowS - 300, nowS + 300]) {
    const r = await call("POST", "/wallet/keys", { body: await keyBody(key, USER, ts) });
    assertEquals(r.status, 200, `ts edge ${ts - nowS}`);
  }
});

Deno.test("wallet/keys: SQL declines map to HTTP status", async () => {
  const key = await TestKey.generate();
  for (const [code, status] of [["FORBIDDEN", 403], ["WALLET_FROZEN", 409], ["UNAUTHENTICATED", 401], ["BAD_REQUEST", 400]] as const) {
    const { call } = setup({ register_key: () => ({ ok: false, code }) });
    const r = await call("POST", "/wallet/keys", { body: await keyBody(key) });
    assertEquals(r.status, status, code);
    assertMatch(r.body, { ok: false, code });
    assert(typeof r.body.message === "string" && r.body.message.length > 0);
  }
});

// ---------------------------------------------------------------------------------------------
// GET /wallet, GET /wallet/events

Deno.test("wallet: GET /wallet and /wallet/events pass the SQL result through", async () => {
  const { call, db } = setup({
    get_wallet: () => ({ ok: true, wallet_id: null, status: "active", balance: 0, next_expiry: null, lots: [], history: [], server_time_ms: 5 }),
    open_events: () => ({ ok: true, events: [{ eid: 1, event_ref: "evt-x", name: "X" }] }),
  });
  let r = await call("GET", "/wallet");
  assertEquals(r.body, { wallet_id: null, status: "active", balance: 0, next_expiry: null, lots: [], history: [], server_time_ms: 5, ok: true });
  assertEquals(db.called("get_wallet")[0].args, { p_user: USER });
  r = await call("GET", "/wallet/events");
  assertEquals(r.status, 200);
  assertMatch(r.body, { ok: true, events: [{ eid: 1, event_ref: "evt-x", name: "X" }] });
  assertEquals(db.called("open_events")[0].args, {});
});

// ---------------------------------------------------------------------------------------------
// Top-ups

Deno.test("wallet/topups: topup without eid creates universal topup", async () => {
  const { call, db } = setup({ create_topup: () => ({ ok: true, topup_id: TOPUP }) });
  const r = await call("POST", "/wallet/topups", { body: { amount: 500 } });
  assertEquals(r.status, 200);
  const co = r.body.checkout as { type: string; order_id: string };
  assertMatch(r.body, { ok: true, topup_id: TOPUP, gateway: "dummy" });
  assertEquals(co.type, "dummy");
  assert(/^dummy_order_[0-9a-f-]{36}$/.test(co.order_id), co.order_id);
  assertEquals(db.called("create_topup")[0].args, {
    p_user: USER,
    p_amount: 500,
    p_gateway: "dummy",
    p_gateway_order_id: co.order_id,
  });
});

Deno.test("wallet/topups: topup with legacy eid still works (eid ignored, never sent to SQL)", async () => {
  for (const eid of [3, 0, -1, 2 ** 31, "x", null]) {
    const { call, db } = setup({ create_topup: () => ({ ok: true, topup_id: TOPUP }) });
    const r = await call("POST", "/wallet/topups", { body: { eid, amount: 500 } });
    assertEquals(r.status, 200, `eid ${String(eid)}`);
    assertMatch(r.body, { ok: true, topup_id: TOPUP, gateway: "dummy" });
    const a = db.called("create_topup")[0].args;
    assertEquals(Object.keys(a).sort(), ["p_amount", "p_gateway", "p_gateway_order_id", "p_user"]);
    assertEquals(a.p_amount, 500);
  }
});

Deno.test("wallet/topups: GATEWAY_MODE other than dummy -> 503 on both top-up routes", async () => {
  for (const env of [{}, { GATEWAY_MODE: "razorpay" }, { GATEWAY_MODE: "DUMMY" }]) {
    const { call, db } = setup({}, env);
    let r = await call("POST", "/wallet/topups", { body: { amount: 500 } });
    assertEquals(r.status, 503, JSON.stringify(env));
    assertMatch(r.body, { ok: false, code: "INTERNAL" });
    r = await call("POST", `/wallet/topups/${TOPUP}/complete`, { body: {} });
    assertEquals(r.status, 503);
    assertEquals(db.calls.filter((c) => c.name !== "flags_for").length, 0);
  }
});

Deno.test("wallet/topups: validates amount as an integer", async () => {
  const { call, db } = setup({ create_topup: () => ({ ok: true, topup_id: TOPUP }) });
  for (const body of [
    { eid: 3, amount: 100.5 },
    { eid: 3, amount: "500" },
    { eid: 3, amount: 0 },
    { eid: 3, amount: -5 },
    { eid: 3, amount: 2 ** 53 },
    {},
  ]) {
    const r = await call("POST", "/wallet/topups", { body });
    assertEquals(r.status, 400, JSON.stringify(body));
  }
  assertEquals(db.called("create_topup").length, 0);
});

Deno.test("wallet/topups: SQL declines map (TOPUP_INVALID/EVENT_CLOSED 409, NOT_FOUND 404, WALLET_FROZEN 409)", async () => {
  for (const [code, status] of [["TOPUP_INVALID", 409], ["EVENT_CLOSED", 409], ["NOT_FOUND", 404], ["WALLET_FROZEN", 409]] as const) {
    const { call } = setup({ create_topup: () => ({ ok: false, code }) });
    const r = await call("POST", "/wallet/topups", { body: { amount: 500 } });
    assertEquals(r.status, status, code);
    assertMatch(r.body, { ok: false, code });
  }
});

Deno.test("wallet/topups/{id}/complete: owner completes with dummy_pay_<id>", async () => {
  const { call, db } = setup({
    topup_owner: () => ({ ok: true, user_id: USER, gateway_order_id: "dummy_order_x", amount: 500, status: "created" }),
    credit_topup: () => ({ ok: true, topup_id: TOPUP, status: "credited", balance: 500 }),
  });
  let r = await call("POST", `/wallet/topups/${TOPUP}/complete`);
  assertEquals(r.status, 200);
  assertEquals(r.body, { status: "credited", balance: 500, ok: true });
  assertEquals(db.called("topup_owner")[0].args, { p_topup: TOPUP });
  assertEquals(db.called("credit_topup")[0].args, {
    p_gateway_order_id: "dummy_order_x",
    p_gateway_payment_id: `dummy_pay_${TOPUP}`,
    p_amount: 500,
  });
  r = await call("POST", `/wallet/topups/${TOPUP.toUpperCase()}/complete`, { body: {} });
  assertEquals(r.status, 200, "upper-case id is normalised");
  assertEquals(db.called("topup_owner")[1].args, { p_topup: TOPUP });
});

Deno.test("wallet/topups/{id}/complete: not the owner / unknown / bad id", async () => {
  const { call, db } = setup({
    topup_owner: (a) =>
      a.p_topup === TOPUP
        ? { ok: true, user_id: OTHER, gateway_order_id: "o", amount: 500, status: "created" }
        : { ok: false, code: "NOT_FOUND" },
    credit_topup: () => ({ ok: true, status: "credited", balance: 1 }),
  });
  let r = await call("POST", `/wallet/topups/${TOPUP}/complete`);
  assertEquals(r.status, 404, "someone else's topup");
  r = await call("POST", `/wallet/topups/55555555-5555-4555-8555-555555555555/complete`);
  assertEquals(r.status, 404, "unknown");
  r = await call("POST", `/wallet/topups/not-a-uuid/complete`);
  assertEquals(r.status, 400, "bad id");
  r = await call("POST", `/wallet/topups/${TOPUP}/complete`, { body: "{" });
  assertEquals(r.status, 400, "bad json");
  assertEquals(db.called("credit_topup").length, 0);
});

Deno.test("wallet/topups/{id}/complete: credit_topup declines map", async () => {
  for (const [code, status] of [["TOPUP_INVALID", 409], ["NOT_FOUND", 404]] as const) {
    const { call } = setup({
      topup_owner: () => ({ ok: true, user_id: USER, gateway_order_id: "o", amount: 500, status: "created" }),
      credit_topup: () => ({ ok: false, code }),
    });
    const r = await call("POST", `/wallet/topups/${TOPUP}/complete`);
    assertEquals(r.status, status);
    assertMatch(r.body, { ok: false, code });
  }
});

// ---------------------------------------------------------------------------------------------
// Admin Receive Tokens: POST /wallet/admin/receive, GET /wallet/admin/receipts

const NOW_S = NOW / 1000;
const KID = 12;
const RECEIPT = "55555555-5555-4555-8555-555555555555";
const payerKey = await TestKey.generate();
const strangerKey = await TestKey.generate();

function adminSetup(handlers: Record<string, (a: Record<string, unknown>) => unknown> = {}, isAdmin = true, partyAdmin = false) {
  return setup({
    flags_for: () => ({ wallet_enabled: true, staff: [], is_admin: isAdmin, party_admin: partyAdmin }),
    key_for_verify: () => ({ ok: true, public_key_b64: payerKey.publicB64, wallet_id: WID, status: "active", wallet_status: "active" }),
    admin_receive: (a) => ({ ok: true, status: "APPROVED", receipt_id: RECEIPT, amount: a.p_amount, balance: 700, replay: false }),
    admin_receipts: () => ({ ok: true, receipts: [{ id: RECEIPT, amount: 300, order_id: "rcv-1", accepted_at: "2026-11-16T12:00:00+00:00" }] }),
    admin_find_replay: () => ({ ok: true, found: false }),
    ...handlers,
  });
}

async function receiveBody(
  over: Partial<{ eid: number; wid: string; kid: number; ctr: number; amt: number; ts: number }> = {},
  extra: Record<string, unknown> = {},
  key = payerKey,
) {
  const f = { eid: 0, wid: WID, kid: KID, ctr: 5, amt: 300, ts: NOW_S - 2, ...over };
  return { qr: await key.qr(f), amount: 300, order_id: "rcv-1", eid: 7, ...extra };
}

Deno.test("wallet/admin/receive: non-admin -> 403 NOT_ADMIN before any QR work", async () => {
  const { call, db } = adminSetup({}, false);
  const r = await call("POST", "/wallet/admin/receive", { body: await receiveBody() });
  assertEquals(r.status, 403);
  assertMatch(r.body, { ok: false, code: "NOT_ADMIN", message: "Only RAVERS.IN admins can receive tokens." });
  assertEquals(db.calls.map((c) => c.name), ["flags_for"]);
  const g = await call("GET", "/wallet/admin/receipts");
  assertEquals(g.status, 403);
  assertMatch(g.body, { ok: false, code: "NOT_ADMIN" });
  assertEquals(db.called("admin_receipts").length, 0);
});

Deno.test("wallet/admin/receive: receive passes eid as p_party", async () => {
  const { call, db } = adminSetup();
  await call("POST", "/wallet/admin/receive", { body: await receiveBody({}, { eid: 42 }) });
  assertEquals(db.called("admin_receive")[0].args.p_party, 42);
  assertEquals(db.called("admin_receive")[0].args.p_eid, 0, "p_eid stays the QR's signed eid");
});

Deno.test("wallet/admin/receive: receive without eid is BAD_REQUEST", async () => {
  const { call, db } = adminSetup();
  const r = await call("POST", "/wallet/admin/receive", { body: await receiveBody({}, { eid: undefined }) });
  assertEquals(r.status, 400);
  assertMatch(r.body, { ok: false, code: "BAD_REQUEST" });
  assertEquals(db.called("admin_receive").length, 0);
});

Deno.test("wallet/admin/receive: party admin (is_admin false) is allowed on receive and receipts", async () => {
  const { call, db } = adminSetup({}, false, true);
  const r = await call("POST", "/wallet/admin/receive", { body: await receiveBody() });
  assertEquals(r.status, 200);
  assertMatch(r.body, { ok: true, status: "APPROVED" });
  assertEquals(db.called("admin_receive").length, 1);
  assertEquals((await call("GET", "/wallet/admin/receipts")).status, 200);
});

Deno.test("wallet/admin/receive: plain user (neither flag) is refused 403", async () => {
  const { call, db } = adminSetup({}, false, false);
  const r = await call("POST", "/wallet/admin/receive", { body: await receiveBody() });
  assertEquals(r.status, 403);
  assertMatch(r.body, { ok: false, code: "NOT_ADMIN" });
  assertEquals(db.called("admin_receive").length, 0);
});

Deno.test("wallet/admin/receive: PARTY_CLOSED from SQL is a 200 DECLINED with the closed message", async () => {
  const { call } = adminSetup({ admin_receive: () => ({ ok: false, status: "DECLINED", code: "PARTY_CLOSED" }) });
  const r = await call("POST", "/wallet/admin/receive", { body: await receiveBody() });
  assertEquals(r.status, 200);
  assertMatch(r.body, { ok: true, status: "DECLINED", code: "PARTY_CLOSED", message: "This party is closed for payments." });
});

Deno.test("wallet/admin/receive: approved passes the decoded QR fields to wallet_svc_admin_receive", async () => {
  const { call, db } = adminSetup();
  const r = await call("POST", "/wallet/admin/receive", { body: await receiveBody() });
  assertEquals(r.status, 200);
  assertEquals(r.body, { status: "APPROVED", receipt_id: RECEIPT, amount: 300, replay: false, message: "Payment approved", ok: true });
  assertEquals(db.called("key_for_verify")[0].args, { p_kid: KID });
  assertEquals(db.called("admin_receive")[0].args, {
    p_admin: USER,
    p_kid: KID,
    p_ctr: 5,
    p_wid: WID,
    p_eid: 0,
    p_amount: 300,
    p_order_id: "rcv-1",
    p_signed_ts: NOW_S - 2,
    p_party: 7,
  });
  assert(!("balance" in r.body), "the payer's balance is not shown to the admin");
});

Deno.test("wallet/admin/receive: replay reads 'Already paid'", async () => {
  const { call } = adminSetup({
    admin_receive: () => ({ ok: true, status: "APPROVED", receipt_id: RECEIPT, amount: 300, balance: 700, replay: true }),
  });
  const r = await call("POST", "/wallet/admin/receive", { body: await receiveBody() });
  assertMatch(r.body, { ok: true, status: "APPROVED", replay: true, message: "Already paid ✓" });
});

Deno.test("wallet/admin/receive: QR declines (BAD_QR, BAD_SIGNATURE, AMOUNT_MISMATCH, EXPIRED, WRONG_EVENT, WALLET_FROZEN)", async () => {
  const cases: [string, () => Promise<unknown>, string, Record<string, (a: Record<string, unknown>) => unknown>?][] = [
    ["garbage", () => Promise.resolve({ qr: "RVR1:nope", amount: 300, order_id: "rcv-1", eid: 7 }), "BAD_QR"],
    ["signed by another key", () => receiveBody({}, {}, strangerKey), "BAD_SIGNATURE"],
    ["amt != amount", () => receiveBody({ amt: 299 }), "AMOUNT_MISMATCH"],
    ["older than the window", () => receiveBody({ ts: NOW_S - 181 }), "EXPIRED"],
    ["too far ahead", () => receiveBody({ ts: NOW_S + 61 }), "EXPIRED"],
    ["signed for an event", () => receiveBody({ eid: 4 }), "WRONG_EVENT"],
    ["unknown kid", () => receiveBody(), "WALLET_FROZEN", { key_for_verify: () => ({ ok: false, code: "WALLET_FROZEN" }) }],
    ["revoked key", () => receiveBody(), "WALLET_FROZEN", {
      key_for_verify: () => ({ ok: true, public_key_b64: payerKey.publicB64, wallet_id: WID, status: "revoked", wallet_status: "active" }),
    }],
    ["wid mismatch", () => receiveBody({ wid: OTHER }), "WALLET_FROZEN"],
  ];
  for (const [name, body, code, h] of cases) {
    const { call, db } = adminSetup(h ?? {});
    const r = await call("POST", "/wallet/admin/receive", { body: await body() });
    assertEquals(r.status, 200, name);
    assertMatch(r.body, { ok: true, status: "DECLINED", code }, name);
    assert(typeof r.body.message === "string" && (r.body.message as string).length > 0, name);
    assertEquals(db.called("admin_receive").length, 0, `${name}: nothing charged`);
  }
});

Deno.test("wallet/admin/receive: body validation -> 400", async () => {
  const { call, db } = adminSetup();
  for (const body of [
    { amount: 300, order_id: "rcv-1" },
    { ...(await receiveBody()), amount: 0 },
    { ...(await receiveBody()), amount: 1.5 },
    { ...(await receiveBody()), amount: "300" },
    { ...(await receiveBody()), order_id: "bad order!" },
    { ...(await receiveBody()), order_id: undefined },
    { ...(await receiveBody()), eid: undefined },
    { ...(await receiveBody()), eid: 0 },
    { ...(await receiveBody()), eid: -3 },
    { ...(await receiveBody()), eid: 1.5 },
    { ...(await receiveBody()), eid: "7" },
    { ...(await receiveBody()), eid: 2147483648 },
  ]) {
    const r = await call("POST", "/wallet/admin/receive", { body });
    assertEquals(r.status, 400, JSON.stringify(body));
    assertMatch(r.body, { ok: false, code: "BAD_REQUEST" });
  }
  assertEquals(db.called("admin_receive").length, 0);
});

Deno.test("wallet/admin/receive: SQL declines are 200 DECLINED; SQL NOT_ADMIN is 403", async () => {
  for (const code of ["CODE_USED", "INSUFFICIENT_FUNDS", "ORDER_ALREADY_PAID", "WALLET_FROZEN", "AMOUNT_MISMATCH", "WRONG_EVENT"]) {
    const { call } = adminSetup({ admin_receive: () => ({ ok: false, status: "DECLINED", code }) });
    const r = await call("POST", "/wallet/admin/receive", { body: await receiveBody() });
    assertEquals(r.status, 200, code);
    assertMatch(r.body, { ok: true, status: "DECLINED", code }, code);
  }
  const { call } = adminSetup({ admin_receive: () => ({ ok: false, status: "DECLINED", code: "NOT_ADMIN" }) });
  const r = await call("POST", "/wallet/admin/receive", { body: await receiveBody() });
  assertEquals(r.status, 403, "revoked between the flag check and SQL");
  assertMatch(r.body, { ok: false, code: "NOT_ADMIN" });
  const bad = adminSetup({ admin_receive: () => ({ ok: false, status: "DECLINED", code: "SOMETHING_NEW" }) });
  const r2 = await bad.call("POST", "/wallet/admin/receive", { body: await receiveBody() });
  assertEquals(r2.status, 500);
});

Deno.test("wallet/admin/receipts: lists the admin's own receipts", async () => {
  const { call, db } = adminSetup();
  const r = await call("GET", "/wallet/admin/receipts");
  assertEquals(r.status, 200);
  assertEquals(r.body, {
    receipts: [{ id: RECEIPT, amount: 300, order_id: "rcv-1", accepted_at: "2026-11-16T12:00:00+00:00" }],
    ok: true,
  });
  assertEquals(db.called("admin_receipts")[0].args, { p_admin: USER });
  assertEquals((await call("POST", "/wallet/admin/receipts", { body: {} })).status, 405);
  assertEquals((await call("GET", "/wallet/admin/receive")).status, 405);
});

Deno.test("wallet/admin/receive: a late retry of a committed receipt gets its original outcome, not EXPIRED / WALLET_FROZEN", async () => {
  const replay = () => ({ ok: true, found: true, status: "APPROVED", receipt_id: RECEIPT, amount: 300, balance: 700, replay: true });
  const revoked = () => ({ ok: true, public_key_b64: payerKey.publicB64, wallet_id: WID, status: "revoked", wallet_status: "active" });
  for (const [name, body, h] of [
    ["after the window", () => receiveBody({ ts: NOW_S - 600 }), {}],
    ["key revoked since", () => receiveBody(), { key_for_verify: revoked }],
  ] as const) {
    const { call, db } = adminSetup({ admin_find_replay: replay, ...h });
    const r = await call("POST", "/wallet/admin/receive", { body: await body() });
    assertEquals(r.status, 200, name);
    assertMatch(r.body, { ok: true, status: "APPROVED", receipt_id: RECEIPT, amount: 300, replay: true, message: "Already paid ✓" }, name);
    assertEquals(db.called("admin_find_replay")[0].args, { p_admin: USER, p_kid: KID, p_ctr: 5, p_order_id: "rcv-1", p_amount: 300 }, name);
    assertEquals(db.called("admin_receive").length, 0, `${name}: nothing charged`);
  }
  // the code was charged otherwise -> CODE_USED; nothing found -> the original decline
  let s = adminSetup({ admin_find_replay: () => ({ ok: true, found: true, status: "CODE_USED" }) });
  assertMatch((await s.call("POST", "/wallet/admin/receive", { body: await receiveBody({ ts: NOW_S - 600 }) })).body, { status: "DECLINED", code: "CODE_USED" });
  s = adminSetup();
  assertMatch((await s.call("POST", "/wallet/admin/receive", { body: await receiveBody({ ts: NOW_S - 600 }) })).body, { status: "DECLINED", code: "EXPIRED" });
  // the lookup uses the signed amount: a signed 300 sent as 299 is AMOUNT_MISMATCH even after the window
  s = adminSetup({ admin_find_replay: replay });
  assertMatch((await s.call("POST", "/wallet/admin/receive", { body: await receiveBody({ ts: NOW_S - 600 }, { amount: 299 }) })).body, { status: "DECLINED", code: "AMOUNT_MISMATCH" });
  // a lookup failure falls back to the plain decline
  s = adminSetup({ admin_find_replay: () => ({ ok: false, code: "SOMETHING" }) });
  assertMatch((await s.call("POST", "/wallet/admin/receive", { body: await receiveBody({ ts: NOW_S - 600 }) })).body, { status: "DECLINED", code: "EXPIRED" });
});
