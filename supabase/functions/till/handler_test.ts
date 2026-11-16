// Unit tests for the till function with fake deps.
// deno test --allow-read till/handler_test.ts   (from supabase/functions)

import { b64encode } from "../_shared/auth.ts";
import { CODES, messageFor } from "../_shared/errors.ts";
import { setLogSink } from "../_shared/http.ts";
import { decodeQr, encodeQr } from "../_shared/qr.ts";
import { assert, assertEquals, assertMatch } from "../_shared/testing/assert.ts";
import { TestKey, tillHeaders } from "../_shared/testing/crypto.ts";
import { bodyOf, FakeAuth, FakeDb, makeDeps, makeReq, makeTillReq, rawBody, type ReqOpts } from "../_shared/testing/fake.ts";
import { handle, MAX_QR_WINDOW_S } from "./handler.ts";

const logs: string[] = [];
setLogSink((_l, line) => logs.push(line));

const USER = "11111111-1111-4111-8111-111111111111";
const TILL = "66666666-6666-4666-8666-666666666666";
const VENDOR = "77777777-7777-4777-8777-777777777777";
const ORG = "88888888-8888-4888-8888-888888888888";
const WID = "33333333-3333-4333-8333-333333333333";
const PAY = "99999999-9999-4999-8999-999999999999";
const NOW = 1_800_000_000_000;
const NOW_S = NOW / 1000;
const EID = 4;
const KID = 12;

const tillKey = await TestKey.generate();
const payerKey = await TestKey.generate();
const strangerKey = await TestKey.generate();

type H = Record<string, (a: Record<string, unknown>) => unknown>;

function setup(handlers: H = {}, env: Record<string, string | undefined> = {}) {
  const db = new FakeDb({
    flags_for: () => ({ wallet_enabled: true, staff: [], is_admin: false }),
    till_context: () => ({
      ok: true,
      till_id: TILL,
      eid: EID,
      vendor_id: VENDOR,
      organizer_id: ORG,
      role: "organizer",
      public_key_b64: tillKey.publicB64,
    }),
    key_for_verify: () => ({ ok: true, public_key_b64: payerKey.publicB64, wallet_id: WID, status: "active", wallet_status: "active" }),
    redeem: (a) => ({ ok: true, status: "APPROVED", payment_id: PAY, amount: a.p_amount, balance: 550, replay: false }),
    find_replay: () => ({ ok: true, found: false }),
    log_decline: () => ({ ok: true }),
    ...handlers,
  });
  const auth = new FakeAuth().add("tok-user", USER);
  const deps = makeDeps(db, auth, env, NOW);
  /** Till-signed call. */
  const call = async (method: string, path: string, o: ReqOpts & { ts?: number; key?: TestKey } = {}) => {
    const req = await makeTillReq("till", method, path, o.key ?? tillKey, TILL, o.ts ?? NOW_S, o);
    const res = await handle(req, deps);
    return { status: res.status, body: await bodyOf(res) };
  };
  /** Unsigned call. */
  const plain = async (method: string, path: string, o: ReqOpts = {}) => {
    const res = await handle(makeReq("till", method, path, o), deps);
    return { status: res.status, body: await bodyOf(res) };
  };
  return { db, deps, call, plain };
}

function qrFields(over: Partial<{ eid: number; wid: string; kid: number; ctr: number; amt: number; ts: number }> = {}) {
  return { eid: EID, wid: WID, kid: KID, ctr: 5, amt: 450, ts: NOW_S - 2, ...over };
}

async function redeemBody(over: Parameters<typeof qrFields>[0] = {}, extra: Record<string, unknown> = {}, key = payerKey) {
  return { qr: await key.qr(qrFields(over)), order_total: 450, order_id: "order-1", ...extra };
}

// ---------------------------------------------------------------------------------------------
// Routing, auth, flag, body

Deno.test("till: both URL forms route; unknown route 404; wrong method 405", async () => {
  const { call, db } = setup({ till_sync: () => ({ ok: true, menu: [], role: "staff" }) });
  for (const short of [false, true]) {
    const r = await call("GET", "/tills/sync", { short });
    assertEquals(r.status, 200, `short=${short}`);
    assertMatch(r.body, { ok: true, menu: [], role: "staff" });
  }
  const before = db.calls.length;
  for (const [m, p, s] of [["GET", "/tills/nope", 404], ["GET", "/payments", 404], ["GET", "/payments/redeem", 405], ["POST", "/tills/sync", 405], ["PUT", "/tills/register", 405], ["GET", `/payments/${PAY}/refund`, 405], ["POST", "/events/4/settlement", 405], ["GET", "/events/4/close", 405]] as const) {
    const r = await call(m, p);
    assertEquals(r.status, s, `${m} ${p}`);
  }
  assertEquals(db.calls.length, before, "routing errors do no DB work");
});

Deno.test("till: missing / unknown JWT -> 401 on every route", async () => {
  const { plain, db } = setup();
  for (const [m, p] of [["POST", "/tills/register"], ["GET", "/tills/sync"], ["POST", "/payments/redeem"], ["GET", "/tills/payments"], ["POST", `/payments/${PAY}/refund`], ["POST", `/wallets/${WID}/freeze`], ["POST", `/wallets/${WID}/unfreeze`], ["GET", "/events/4/settlement"], ["POST", "/events/4/close"]]) {
    for (const token of [null, "bad"]) {
      const r = await plain(m, p, { token, body: m === "POST" ? {} : undefined });
      assertEquals(r.status, 401, `${m} ${p} ${token}`);
      assertMatch(r.body, { ok: false, code: "UNAUTHENTICATED" });
    }
  }
  assertEquals(db.calls.length, 0);
});

Deno.test("till: flag off -> 403 WALLET_DISABLED on every route (before till checks)", async () => {
  const { call, db } = setup({ flags_for: () => ({ wallet_enabled: false, staff: [{ eid: 4 }], is_admin: true }) });
  for (const [m, p] of [["POST", "/tills/register"], ["GET", "/tills/sync"], ["POST", "/payments/redeem"], ["GET", "/tills/payments"], ["POST", `/payments/${PAY}/refund`], ["POST", `/wallets/${WID}/freeze`], ["POST", `/wallets/${WID}/unfreeze`], ["GET", "/events/4/settlement"], ["POST", "/events/4/close"]]) {
    const r = await call(m, p, { body: m === "POST" ? await redeemBody() : undefined });
    assertEquals(r.status, 403, `${m} ${p}`);
    assertMatch(r.body, { ok: false, code: "WALLET_DISABLED" });
  }
  assert(db.calls.every((c) => c.name === "flags_for"));
});

Deno.test("till: body over 8 KB -> 400 before any DB call", async () => {
  const { call, db } = setup();
  const r = await call("POST", "/payments/redeem", { body: { qr: "x".repeat(9000), order_total: 1, order_id: "a" } });
  assertEquals(r.status, 400);
  assertMatch(r.body, { ok: false, code: "BAD_REQUEST", message: "Request body too large" });
  assertEquals(db.calls.length, 0);
});

// ---------------------------------------------------------------------------------------------
// Till signature

Deno.test("till sig: missing or malformed headers -> 401, no till lookup", async () => {
  const { deps, db } = setup();
  const body = rawBody(await redeemBody());
  const good = await tillHeaders(tillKey, TILL, "POST", "/payments/redeem", body, NOW_S);
  const variants: [string, Record<string, string | undefined>][] = [
    ["no id", { "x-till-id": undefined }],
    ["no ts", { "x-till-ts": undefined }],
    ["no sig", { "x-till-sig": undefined }],
    ["bad id", { "x-till-id": "till-1" }],
    ["ts not digits", { "x-till-ts": "17e8" }],
    ["ts negative", { "x-till-ts": "-5" }],
    ["ts too long", { "x-till-ts": "1".repeat(16) }],
    ["sig not base64", { "x-till-sig": "***" }],
    ["sig 63 bytes", { "x-till-sig": b64encode(new Uint8Array(63)) }],
  ];
  for (const [name, change] of variants) {
    const h: Record<string, string> = {};
    for (const [k, v] of Object.entries({ ...good, ...change })) if (v !== undefined) h[k] = v;
    const res = await handle(makeReq("till", "POST", "/payments/redeem", { body, headers: h }), deps);
    assertEquals(res.status, 401, name);
    assertMatch(await bodyOf(res), { ok: false, code: "UNAUTHENTICATED" }, name);
  }
  assertEquals(db.called("till_context").length, 0);
});

Deno.test("till sig: stale or future ts beyond 300 s -> 401; edges accepted", async () => {
  const { call, db } = setup({ till_sync: () => ({ ok: true }) });
  for (const d of [-301, 301, -3600]) {
    const r = await call("GET", "/tills/sync", { ts: NOW_S + d });
    assertEquals(r.status, 401, `delta ${d}`);
    assertMatch(r.body, { code: "UNAUTHENTICATED" });
  }
  assertEquals(db.called("till_context").length, 0, "no lookup for a stale ts");
  for (const d of [-300, 300]) assertEquals((await call("GET", "/tills/sync", { ts: NOW_S + d })).status, 200, `edge ${d}`);
});

Deno.test("till sig: wrong key, path, method, body or ts in the signature -> 401", async () => {
  const { deps, db } = setup();
  const bodyObj = await redeemBody();
  const body = rawBody(bodyObj);
  const send = async (h: Record<string, string>, b = body) => {
    const res = await handle(makeReq("till", "POST", "/payments/redeem", { body: b, headers: h }), deps);
    return { status: res.status, body: await bodyOf(res) };
  };
  const cases: [string, Record<string, string>, Uint8Array?][] = [
    ["other key", await tillHeaders(strangerKey, TILL, "POST", "/payments/redeem", body, NOW_S)],
    ["full path signed", await tillHeaders(tillKey, TILL, "POST", "/functions/v1/till/payments/redeem", body, NOW_S)],
    ["other route signed", await tillHeaders(tillKey, TILL, "POST", "/tills/sync", body, NOW_S)],
    ["GET signed", await tillHeaders(tillKey, TILL, "GET", "/payments/redeem", body, NOW_S)],
    ["ts header differs from signed ts", { ...(await tillHeaders(tillKey, TILL, "POST", "/payments/redeem", body, NOW_S)), "x-till-ts": String(NOW_S - 1) }],
    ["body tampered", await tillHeaders(tillKey, TILL, "POST", "/payments/redeem", body, NOW_S), rawBody({ ...bodyObj, order_total: 45 })],
  ];
  for (const [name, h, b] of cases) {
    const r = await send(h, b);
    assertEquals(r.status, 401, name);
    assertMatch(r.body, { ok: false, code: "UNAUTHENTICATED" }, name);
  }
  assertEquals(db.called("redeem").length, 0);
  assertEquals(db.called("till_context")[0].args, { p_till: TILL, p_user: USER });
});

Deno.test("till sig: the query string is not part of the signed path", async () => {
  const { call, db } = setup({ till_payments: () => ({ ok: true, payments: [] }) });
  const r = await call("GET", "/tills/payments", { query: "?limit=5" });
  assertEquals(r.status, 200);
  assertEquals(db.called("till_payments")[0].args, { p_till: TILL, p_user: USER, p_limit: 5 });
});

Deno.test("till sig: till_context declines map (TILL_NOT_AUTHORISED 403, WRONG_EVENT 409)", async () => {
  for (const [code, status] of [["TILL_NOT_AUTHORISED", 403], ["WRONG_EVENT", 409]] as const) {
    const { call, db } = setup({ till_context: () => ({ ok: false, code }) });
    const r = await call("POST", "/payments/redeem", { body: await redeemBody() });
    assertEquals(r.status, status, code);
    assertMatch(r.body, { ok: false, code });
    assertEquals(db.called("key_for_verify").length, 0);
  }
});

// ---------------------------------------------------------------------------------------------
// POST /tills/register

async function registerBody(over: Record<string, unknown> = {}, key = tillKey, signer = tillKey, signUser = USER) {
  const device = (over.device_id as string) ?? "device-1";
  const ts = (over.ts as number) ?? NOW_S;
  return {
    eid: EID,
    vendor_id: VENDOR,
    device_id: device,
    public_key: key.publicB64,
    ts,
    pop_sig: await signer.signB64(`RVRTILL1|${signUser}|${device}|${ts}`),
    ...over,
  };
}

Deno.test("tills/register: registers with a valid pop and no till signature", async () => {
  const { plain, db } = setup({ register_till: () => ({ ok: true, till_id: TILL }) });
  const r = await plain("POST", "/tills/register", { body: await registerBody() });
  assertEquals(r.status, 200);
  assertEquals(r.body, { till_id: TILL, server_time_ms: NOW, ok: true });
  const a = db.called("register_till")[0].args;
  assertMatch(a, { p_user: USER, p_eid: EID, p_vendor: VENDOR, p_device_id: "device-1" });
  assert(String(a.p_public_key).startsWith("\\x04"));
  assertEquals(db.called("till_context").length, 0);
});

Deno.test("tills/register: rejects bad input and bad pops with 400", async () => {
  const { plain, db } = setup({ register_till: () => ({ ok: true, till_id: TILL }) });
  const offCurve = new Uint8Array(tillKey.publicRaw);
  offCurve[1] ^= 0x40;
  const cases: [string, unknown][] = [
    ["off-curve key", await registerBody({ public_key: b64encode(offCurve) })],
    ["bad vendor", await registerBody({ vendor_id: "v1" })],
    ["eid string", await registerBody({ eid: "4" })],
    ["device with |", await registerBody({ device_id: "a|b" })],
    ["device too long", await registerBody({ device_id: "d".repeat(129) })],
    ["stale pop", await registerBody({ ts: NOW_S - 301 })],
    ["pop by other key", await registerBody({}, tillKey, strangerKey)],
    ["pop for other user", await registerBody({}, tillKey, tillKey, "22222222-2222-4222-8222-222222222222")],
    ["pop for other device", { ...(await registerBody()), device_id: "device-2" }],
  ];
  for (const [name, body] of cases) {
    const r = await plain("POST", "/tills/register", { body });
    assertEquals(r.status, 400, name);
    assertMatch(r.body, { code: "BAD_REQUEST" }, name);
  }
  assertEquals(db.called("register_till").length, 0);
});

Deno.test("tills/register: SQL declines map", async () => {
  for (const [code, status] of [["RATE_LIMITED", 429], ["TILL_NOT_AUTHORISED", 403], ["WRONG_EVENT", 409], ["NOT_FOUND", 404], ["BAD_REQUEST", 400]] as const) {
    const { plain } = setup({ register_till: () => ({ ok: false, code }) });
    const r = await plain("POST", "/tills/register", { body: await registerBody() });
    assertEquals(r.status, status, code);
    assertMatch(r.body, { ok: false, code });
  }
});

// ---------------------------------------------------------------------------------------------
// POST /payments/redeem

Deno.test("redeem: APPROVED passes the decoded fields to wallet_svc_redeem", async () => {
  const { call, db } = setup();
  const r = await call("POST", "/payments/redeem", { body: await redeemBody() });
  assertEquals(r.status, 200);
  assertEquals(r.body, { status: "APPROVED", payment_id: PAY, amount: 450, balance: 550, replay: false, message: "Payment approved", ok: true });
  assertEquals(db.called("key_for_verify")[0].args, { p_kid: KID });
  assertEquals(db.called("redeem")[0].args, {
    p_till: TILL,
    p_user: USER,
    p_kid: KID,
    p_ctr: 5,
    p_wid: WID,
    p_eid: EID,
    p_amount: 450,
    p_order_id: "order-1",
    p_signed_ts: NOW_S - 2,
  });
});

Deno.test("redeem: replay says Already paid", async () => {
  const { call } = setup({ redeem: () => ({ ok: true, status: "APPROVED", payment_id: PAY, amount: 450, balance: 550, replay: true }) });
  const r = await call("POST", "/payments/redeem", { body: await redeemBody() });
  assertMatch(r.body, { ok: true, status: "APPROVED", replay: true, message: "Already paid ✓" });
});

function expectDecline(r: { status: number; body: Record<string, unknown> }, code: string, name = code) {
  assertEquals(r.status, 200, name);
  assertEquals(r.body, { ok: true, status: "DECLINED", code, message: messageFor(code as never) }, name);
}

Deno.test("redeem: BAD_QR for anything that does not decode (200 DECLINED)", async () => {
  const { call, db } = setup();
  const good = (await redeemBody()).qr;
  for (const qr of ["", "hello", "RVR2:" + good.slice(5), good + "0", good.slice(0, -3), "RVR1:" + "A".repeat(600)]) {
    const r = await call("POST", "/payments/redeem", { body: { qr, order_total: 450, order_id: "o1" } });
    await expectDecline(r, "BAD_QR", qr.slice(0, 12));
  }
  assertEquals(db.called("key_for_verify").length, 0);
});

Deno.test("redeem: malformed request fields -> 400", async () => {
  const { call, db } = setup();
  const qr = (await redeemBody()).qr;
  for (const body of [{ order_total: 450, order_id: "o" }, { qr: 5, order_total: 450, order_id: "o" }, { qr, order_total: 450.5, order_id: "o" }, { qr, order_total: "450", order_id: "o" }, { qr, order_total: 0, order_id: "o" }]) {
    const r = await call("POST", "/payments/redeem", { body });
    assertEquals(r.status, 400, JSON.stringify(body).slice(0, 60));
  }
  // order_id is validated after the amount check (and before any debit).
  for (const order_id of [undefined, "", "a".repeat(65), "has space", "semi;colon", 42]) {
    const r = await call("POST", "/payments/redeem", { body: { qr, order_total: 450, order_id } });
    assertEquals(r.status, 400, `order_id ${order_id}`);
  }
  assertEquals(db.called("redeem").length, 0);
});

Deno.test("redeem: key lookup failures -> WALLET_FROZEN", async () => {
  const variants: [string, unknown][] = [
    ["missing kid", { ok: false, code: "WALLET_FROZEN" }],
    ["revoked key", { ok: true, public_key_b64: payerKey.publicB64, wallet_id: WID, status: "revoked", wallet_status: "active" }],
    ["frozen wallet", { ok: true, public_key_b64: payerKey.publicB64, wallet_id: WID, status: "active", wallet_status: "frozen" }],
    ["key of another wallet", { ok: true, public_key_b64: payerKey.publicB64, wallet_id: "33333333-3333-4333-8333-333333333334", status: "active", wallet_status: "active" }],
    ["garbage", null],
  ];
  for (const [name, res] of variants) {
    const { call, db } = setup({ key_for_verify: () => res });
    await expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody() }), "WALLET_FROZEN", name);
    assertEquals(db.called("redeem").length, 0, name);
  }
});

Deno.test("redeem: wid in upper case still matches", async () => {
  const { call } = setup({ key_for_verify: () => ({ ok: true, public_key_b64: payerKey.publicB64, wallet_id: WID.toUpperCase(), status: "active", wallet_status: "active" }) });
  assertMatch((await call("POST", "/payments/redeem", { body: await redeemBody() })).body, { status: "APPROVED" });
});

Deno.test("redeem: BAD_SIGNATURE for a tampered amount or a QR signed by another key", async () => {
  const { call, db } = setup();
  const qr = (await redeemBody()).qr;
  const d = decodeQr(qr);
  const tampered = encodeQr({ v: 1, eid: d.eid, wid: d.wid, kid: d.kid, ctr: d.ctr, amt: 45, ts: d.ts }, d.sig);
  await expectDecline(await call("POST", "/payments/redeem", { body: { qr: tampered, order_total: 45, order_id: "o1" } }), "BAD_SIGNATURE", "tampered");
  await expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody({}, {}, strangerKey) }), "BAD_SIGNATURE", "stranger");
  assertEquals(db.called("redeem").length, 0);
});

Deno.test("redeem: EXPIRED outside [now-180, now+60]; edges accepted; env overrides", async () => {
  const { call, db } = setup();
  await expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 181 }) }), "EXPIRED", "old");
  await expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S + 61 }) }), "EXPIRED", "future");
  await expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody({ ts: 0 }) }), "EXPIRED", "epoch");
  assertEquals(db.called("redeem").length, 0);
  for (const ts of [NOW_S - 180, NOW_S + 60]) {
    assertMatch((await call("POST", "/payments/redeem", { body: await redeemBody({ ts }) })).body, { status: "APPROVED" }, `edge ${ts - NOW_S}`);
  }
  const e = setup({}, { QR_MAX_AGE_S: "30", QR_MAX_FUTURE_S: "0" });
  await expectDecline(await e.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 31 }) }), "EXPIRED", "env age");
  await expectDecline(await e.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S + 1 }) }), "EXPIRED", "env future");
  assertMatch((await e.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 30 }) })).body, { status: "APPROVED" });
});

Deno.test("redeem: AMOUNT_MISMATCH when amt != order_total", async () => {
  const { call, db } = setup();
  await expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody({ amt: 45 }) }), "AMOUNT_MISMATCH");
  await expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody({}, { order_total: 451 }) }), "AMOUNT_MISMATCH");
  assertEquals(db.called("redeem").length, 0);
});

Deno.test("redeem: every SQL decline code is a 200 DECLINED with its message", async () => {
  const sqlCodes = ["RATE_LIMITED", "TILL_NOT_AUTHORISED", "WRONG_EVENT", "EVENT_CLOSED", "WALLET_FROZEN", "AMOUNT_MISMATCH", "CODE_USED", "ORDER_ALREADY_PAID", "ALREADY_REVERSED", "INSUFFICIENT_BALANCE"];
  for (const code of sqlCodes) {
    const { call } = setup({ redeem: () => ({ ok: false, status: "DECLINED", code }) });
    await expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody() }), code);
  }
  // Every shared code has a non-empty message.
  for (const c of CODES) assert(messageFor(c).length > 0, c);
  assertEquals(messageFor("ALREADY_REVERSED"), "This payment was refunded");
  assertEquals(messageFor("INSUFFICIENT_BALANCE"), "Not enough tokens for this event");
});

Deno.test("redeem: SQL BAD_REQUEST -> 400; unknown code / thrown error -> 500", async () => {
  let s = setup({ redeem: () => ({ ok: false, status: "DECLINED", code: "BAD_REQUEST" }) });
  assertEquals((await s.call("POST", "/payments/redeem", { body: await redeemBody() })).status, 400);
  s = setup({ redeem: () => ({ ok: false, code: "WHAT" }) });
  assertEquals((await s.call("POST", "/payments/redeem", { body: await redeemBody() })).status, 500);
  s = setup({
    redeem: () => {
      throw new Error("canceling statement due to statement timeout");
    },
  });
  const r = await s.call("POST", "/payments/redeem", { body: await redeemBody() });
  assertEquals(r.status, 500);
  assertEquals(r.body, { ok: false, code: "INTERNAL", message: "Something went wrong" });
});

Deno.test("redeem: logs never contain the QR string", async () => {
  logs.length = 0;
  const { call } = setup();
  const b = await redeemBody();
  await call("POST", "/payments/redeem", { body: b });
  await call("POST", "/payments/redeem", { body: { ...b, order_total: 1 } });
  await call("POST", "/payments/redeem", { body: { ...b, qr: b.qr.slice(0, -2) } });
  assert(logs.length >= 3, "logged something");
  for (const l of logs) {
    assert(!l.includes("RVR1:") && !l.includes(b.qr.slice(5, 40)), `QR leaked into log: ${l}`);
  }
  assert(logs.some((l) => l.includes('"kid":12') && l.includes('"ctr":5')), "kid/ctr logged");
});

// ---------------------------------------------------------------------------------------------
// Reviewer findings + CONTRACT section 6

const PG_INT4_MAX = 2147483647;

Deno.test("redeem: signed eid outside int4 -> 200 DECLINED WRONG_EVENT, never reaches SQL", async () => {
  for (const eid of [PG_INT4_MAX + 1, 2 ** 32, Number.MAX_SAFE_INTEGER]) {
    const { call, db } = setup();
    const r = await call("POST", "/payments/redeem", { body: await redeemBody({ eid }) });
    expectDecline(r, "WRONG_EVENT", `eid ${eid}`);
    assertEquals(db.called("redeem").length, 0, `eid ${eid}`);
    assertEquals(db.called("log_decline").map((c) => c.args), [{ p_till: TILL, p_code: "WRONG_EVENT" }], `eid ${eid} logged`);
  }
  // The int4 maximum itself is a well-formed event id: SQL decides (WRONG_EVENT for this till).
  const { call, db } = setup({ redeem: () => ({ ok: false, status: "DECLINED", code: "WRONG_EVENT" }) });
  expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody({ eid: PG_INT4_MAX }) }), "WRONG_EVENT");
  assertEquals(db.called("redeem")[0].args.p_eid, PG_INT4_MAX);
  assertEquals(db.called("log_decline").length, 0, "SQL declines are logged by SQL, not twice");
  // A forged QR with a huge eid is still BAD_SIGNATURE (signature first).
  const s = setup();
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody({ eid: 2 ** 31 }, {}, strangerKey) }), "BAD_SIGNATURE");
});

Deno.test("redeem accepts eid 0: reaches SQL unchanged (SQL decides)", async () => {
  const { call, db } = setup();
  const r = await call("POST", "/payments/redeem", { body: await redeemBody({ eid: 0 }) });
  assertEquals(r.status, 200, JSON.stringify(r.body));
  assertMatch(r.body, { ok: true, status: "APPROVED" });
  assertEquals(db.called("redeem").length, 1);
  assertEquals(db.called("redeem")[0].args.p_eid, 0);
  assertEquals(db.called("log_decline").length, 0);
});

Deno.test("redeem with another event's eid -> WRONG_EVENT from SQL, passed through, logged once", async () => {
  const { call, db } = setup({ redeem: () => ({ ok: false, status: "DECLINED", code: "WRONG_EVENT" }) });
  expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody({ eid: EID + 1 }) }), "WRONG_EVENT");
  assertEquals(db.called("redeem")[0].args.p_eid, EID + 1);
  assertEquals(db.called("log_decline").length, 0, "SQL logs its own declines");
});

Deno.test("redeem: insufficient funds at a till still declines INSUFFICIENT_BALANCE", async () => {
  const { call } = setup({ redeem: () => ({ ok: false, status: "DECLINED", code: "INSUFFICIENT_BALANCE" }) });
  expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody({ eid: 0 }) }), "INSUFFICIENT_BALANCE");
});

Deno.test("redeem: QR window comes from key_for_verify (app_config); env only as fallback", async () => {
  const keyWith = (age: unknown, future: unknown) => () => ({
    ok: true,
    public_key_b64: payerKey.publicB64,
    wallet_id: WID,
    status: "active",
    wallet_status: "active",
    qr_max_age_s: age,
    qr_max_future_s: future,
  });
  // DB says 30 / 0; env says 600 / 600 -> the DB wins.
  const d = setup({ key_for_verify: keyWith(30, 0) }, { QR_MAX_AGE_S: "600", QR_MAX_FUTURE_S: "600" });
  expectDecline(await d.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 31 }) }), "EXPIRED", "db age");
  expectDecline(await d.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S + 1 }) }), "EXPIRED", "db future");
  assertMatch((await d.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 30 }) })).body, { status: "APPROVED" }, "db age edge");
  assertMatch((await d.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S }) })).body, { status: "APPROVED" }, "db future edge");
  // DB values larger than the defaults are honoured too.
  const wide = setup({ key_for_verify: keyWith(600, 120) });
  assertMatch((await wide.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 600 }) })).body, { status: "APPROVED" }, "db 600");
  assertMatch((await wide.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S + 120 }) })).body, { status: "APPROVED" }, "db +120");
  expectDecline(await wide.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 601 }) }), "EXPIRED", "db 601");
  // Unusable DB values (null / string / negative / float) fall back to env, then to the defaults.
  for (const bad of [null, "30", -1, 1.5, undefined]) {
    const e = setup({ key_for_verify: keyWith(bad, bad) }, { QR_MAX_AGE_S: "30" });
    expectDecline(await e.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 31 }) }), "EXPIRED", `fallback env ${bad}`);
    expectDecline(await e.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S + 61 }) }), "EXPIRED", `fallback default future ${bad}`);
    assertMatch((await e.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S + 60 }) })).body, { status: "APPROVED" }, `default future edge ${bad}`);
  }
});

Deno.test("redeem: every QR window the DB returns is honoured; a rejected DB value is logged", async () => {
  const keyWith = (age: unknown, future: unknown) => () => ({
    ok: true,
    public_key_b64: payerKey.publicB64,
    wallet_id: WID,
    status: "active",
    wallet_status: "active",
    qr_max_age_s: age,
    qr_max_future_s: future,
  });
  // SQL cfg_int_or_null returns at most 6 digits, the edge bound: same limit in both places.
  assertEquals(MAX_QR_WINDOW_S, 999_999);
  const sql = await Deno.readTextFile(new URL("../../migrations/202611050002_wallet_functions.sql", import.meta.url));
  const fn = sql.slice(sql.indexOf("create function wallet_private.cfg_int_or_null"));
  assert(fn.slice(0, 600).includes(`'^[0-9]{1,${String(MAX_QR_WINDOW_S).length}}$'`), "SQL bound matches MAX_QR_WINDOW_S");
  // The largest value is used, no fallback, no warning.
  logs.length = 0;
  const max = setup({ key_for_verify: keyWith(MAX_QR_WINDOW_S, 60) }, { QR_MAX_AGE_S: "30" });
  assertMatch((await max.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - MAX_QR_WINDOW_S }) })).body, { status: "APPROVED" });
  assert(!logs.some((l) => l.includes("qr_window_config_fallback")), "no warning for a usable value");
  // A value beyond the bound (an older SQL) falls back, and says so.
  logs.length = 0;
  const big = setup({ key_for_verify: keyWith(1_000_000, 60) }, { QR_MAX_AGE_S: "30" });
  expectDecline(await big.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 31 }) }), "EXPIRED", "fallback to env 30");
  assert(logs.some((l) => l.includes('"event":"qr_window_config_fallback"') && l.includes('"key":"qr_max_age_s"') && l.includes('"reason":"out_of_range"')), "out of range logged");
  // null (missing / unusable app_config row) is a fallback too, and logged.
  logs.length = 0;
  const nul = setup({ key_for_verify: keyWith(null, 60) });
  expectDecline(await nul.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 181 }) }), "EXPIRED", "fallback default");
  assert(logs.some((l) => l.includes('"event":"qr_window_config_fallback"') && l.includes('"reason":"missing_or_invalid"')), "null logged");
  // A response without the keys at all (no window from the DB) does not warn.
  logs.length = 0;
  const absent = setup();
  assertMatch((await absent.call("POST", "/payments/redeem", { body: await redeemBody() })).body, { status: "APPROVED" });
  assert(!logs.some((l) => l.includes("qr_window_config_fallback")), "absent keys do not warn");
});

Deno.test("redeem: a late retry of a committed redeem gets the original approval, not EXPIRED", async () => {
  const original = { ok: true, found: true, status: "APPROVED", payment_id: PAY, amount: 450, balance: 550, replay: true };
  const { call, db } = setup({ find_replay: () => original });
  const r = await call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 190 }) });
  assertEquals(r.status, 200);
  assertEquals(r.body, { status: "APPROVED", payment_id: PAY, amount: 450, balance: 550, replay: true, message: "Already paid ✓", ok: true });
  assertEquals(db.called("find_replay")[0].args, { p_till: TILL, p_user: USER, p_kid: KID, p_ctr: 5, p_order_id: "order-1", p_amount: 450 });
  assertEquals(db.called("redeem").length, 0, "no new debit attempt");
  assertEquals(db.called("log_decline").length, 0, "an approval is not a decline");
  // Also for a QR from the future beyond the window.
  assertMatch((await call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S + 61 }) })).body, { status: "APPROVED", replay: true });
});

Deno.test("redeem: a retry after the wallet was frozen / key revoked gets the original approval", async () => {
  const original = { ok: true, found: true, status: "APPROVED", payment_id: PAY, amount: 450, balance: 550, replay: true };
  for (const [name, key] of [
    ["frozen wallet", { status: "revoked", wallet_status: "frozen" }],
    ["revoked key", { status: "revoked", wallet_status: "active" }],
  ] as const) {
    const { call, db } = setup({
      key_for_verify: () => ({ ok: true, public_key_b64: payerKey.publicB64, wallet_id: WID, ...key }),
      find_replay: () => original,
    });
    const r = await call("POST", "/payments/redeem", { body: await redeemBody() });
    assertMatch(r.body, { ok: true, status: "APPROVED", payment_id: PAY, replay: true }, name);
    assertEquals(db.called("find_replay").length, 1, name);
    assertEquals(db.called("redeem").length, 0, name);
  }
});

Deno.test("redeem: replay lookup finds nothing -> EXPIRED / WALLET_FROZEN; reversed -> ALREADY_REVERSED", async () => {
  let s = setup();
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 181 }) }), "EXPIRED");
  assertEquals(s.db.called("find_replay").length, 1);
  s = setup({ key_for_verify: () => ({ ok: true, public_key_b64: payerKey.publicB64, wallet_id: WID, status: "active", wallet_status: "frozen" }) });
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 181 }) }), "WALLET_FROZEN", "frozen wins over expired");
  s = setup({ find_replay: () => ({ ok: true, found: true, status: "REVERSED" }) });
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 181 }) }), "ALREADY_REVERSED");
  assertEquals(s.db.called("log_decline").map((c) => c.args.p_code), ["ALREADY_REVERSED"]);
  // An unexpected lookup result is treated as "nothing found".
  s = setup({ find_replay: () => ({ ok: false, code: "BAD_REQUEST" }) });
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 181 }) }), "EXPIRED", "lookup not ok");
  // A thrown lookup error is a 500 like any DB failure (the till shows "payment not taken").
  s = setup({
    find_replay: () => {
      throw new Error("connection refused");
    },
  });
  assertEquals((await s.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 181 }) })).status, 500);
});

Deno.test("redeem: a stale replay whose order_total changed is AMOUNT_MISMATCH, never 'Already paid'", async () => {
  // Response lost, cashier adds items (order id unchanged, total 450 -> 999), rescans the old QR
  // after the window: it must not read as paid. Same answer as inside the window.
  const original = { ok: true, found: true, status: "APPROVED", payment_id: PAY, amount: 450, balance: 50, replay: true };
  for (const [name, ts, key] of [
    ["expired", NOW_S - 1000, undefined],
    ["future", NOW_S + 61, undefined],
    ["frozen", NOW_S - 2, { status: "revoked", wallet_status: "frozen" }],
  ] as const) {
    const { call, db } = setup({
      find_replay: () => original,
      ...(key ? { key_for_verify: () => ({ ok: true, public_key_b64: payerKey.publicB64, wallet_id: WID, ...key }) } : {}),
    });
    expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody({ ts }, { order_total: 999 }) }), "AMOUNT_MISMATCH", name);
    assertEquals(db.called("find_replay")[0].args.p_amount, 450, `${name}: the signed amount is sent`);
    assertEquals(db.called("log_decline").map((c) => c.args.p_code), ["AMOUNT_MISMATCH"], name);
    assertEquals(db.called("redeem").length, 0, name);
  }
  // Inside the window the same rescan was already AMOUNT_MISMATCH.
  const fresh = setup({ find_replay: () => original });
  expectDecline(await fresh.call("POST", "/payments/redeem", { body: await redeemBody({}, { order_total: 999 }) }), "AMOUNT_MISMATCH", "fresh");
  // A refunded payment with a changed total: AMOUNT_MISMATCH too (the amount check comes first, as in the window).
  const rev = setup({ find_replay: () => ({ ok: true, found: true, status: "REVERSED" }) });
  expectDecline(await rev.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 1000 }, { order_total: 999 }) }), "AMOUNT_MISMATCH", "reversed");
  // Nothing found: the contract order applies (EXPIRED before AMOUNT_MISMATCH).
  const none = setup();
  expectDecline(await none.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 1000 }, { order_total: 999 }) }), "EXPIRED", "not found");
});

Deno.test("redeem: a stale replay is only 'Already paid' for the signed amount", async () => {
  // find_replay: same kid/ctr/till/order stored with another amount -> CODE_USED.
  let s = setup({ find_replay: () => ({ ok: true, found: true, status: "CODE_USED" }) });
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 1000 }) }), "CODE_USED");
  assertEquals(s.db.called("log_decline").map((c) => c.args.p_code), ["CODE_USED"]);
  // Defence in depth: an APPROVED lookup whose amount is not the signed amount is never replayed.
  logs.length = 0;
  s = setup({ find_replay: () => ({ ok: true, found: true, status: "APPROVED", payment_id: PAY, amount: 10, balance: 50, replay: true }) });
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 1000 }) }), "CODE_USED", "stored 10, signed 450");
  assert(logs.some((l) => l.includes('"event":"find_replay_amount_mismatch"')), "logged");
  // An unknown lookup status is treated as nothing found.
  s = setup({ find_replay: () => ({ ok: true, found: true, status: "WHAT" }) });
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 1000 }) }), "EXPIRED", "unknown status");
});

Deno.test("redeem: WALLET_FROZEN from SQL (freeze after key_for_verify) still replays a committed payment", async () => {
  const original = { ok: true, found: true, status: "APPROVED", payment_id: PAY, amount: 450, balance: 550, replay: true };
  const sqlFrozen = () => ({ ok: false, status: "DECLINED", code: "WALLET_FROZEN" });
  let s = setup({ redeem: sqlFrozen, find_replay: () => original });
  const r = await s.call("POST", "/payments/redeem", { body: await redeemBody() });
  assertEquals(r.body, { status: "APPROVED", payment_id: PAY, amount: 450, balance: 550, replay: true, message: "Already paid ✓", ok: true });
  assertEquals(s.db.calls.map((c) => c.name), ["flags_for", "till_context", "key_for_verify", "redeem", "find_replay"]);
  assertEquals(s.db.called("find_replay")[0].args, { p_till: TILL, p_user: USER, p_kid: KID, p_ctr: 5, p_order_id: "order-1", p_amount: 450 });
  // Nothing committed: WALLET_FROZEN as before; SQL already logged it, so the edge logs nothing.
  s = setup({ redeem: sqlFrozen });
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody() }), "WALLET_FROZEN", "nothing found");
  assertEquals(s.db.called("find_replay").length, 1);
  assertEquals(s.db.called("log_decline").length, 0, "SQL logged it");
  // A refunded payment -> ALREADY_REVERSED; a stored other amount -> CODE_USED.
  s = setup({ redeem: sqlFrozen, find_replay: () => ({ ok: true, found: true, status: "REVERSED" }) });
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody() }), "ALREADY_REVERSED");
  s = setup({ redeem: sqlFrozen, find_replay: () => ({ ok: true, found: true, status: "CODE_USED" }) });
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody() }), "CODE_USED");
  assertEquals(s.db.called("log_decline").length, 0);
  // Other SQL declines do not trigger the lookup.
  for (const code of ["INSUFFICIENT_BALANCE", "EVENT_CLOSED", "CODE_USED", "WRONG_EVENT"]) {
    s = setup({ redeem: () => ({ ok: false, status: "DECLINED", code }), find_replay: () => original });
    expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody() }), code);
    assertEquals(s.db.called("find_replay").length, 0, code);
  }
});

Deno.test("redeem: the replay lookup runs only for a signature-valid stale QR with a valid order_id", async () => {
  // Fresh + active: straight to redeem, no lookup.
  let s = setup();
  assertMatch((await s.call("POST", "/payments/redeem", { body: await redeemBody() })).body, { status: "APPROVED", replay: false });
  assertEquals(s.db.called("find_replay").length, 0, "fresh QR");
  // Forged signature on a stale QR: BAD_SIGNATURE, no lookup (cannot probe for payments).
  s = setup({ find_replay: () => ({ ok: true, found: true, status: "APPROVED", payment_id: PAY, amount: 450, balance: 550, replay: true }) });
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 500 }, {}, strangerKey) }), "BAD_SIGNATURE");
  assertEquals(s.db.called("find_replay").length, 0, "forged");
  // Unknown kid: WALLET_FROZEN, nothing to verify, no lookup.
  s = setup({ key_for_verify: () => ({ ok: false, code: "WALLET_FROZEN" }), find_replay: () => ({ ok: true, found: true, status: "REVERSED" }) });
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 500 }) }), "WALLET_FROZEN");
  assertEquals(s.db.called("find_replay").length, 0, "unknown kid");
  // Malformed order_id on a stale QR: no lookup (no payment can have it), plain EXPIRED.
  s = setup();
  expectDecline(await s.call("POST", "/payments/redeem", { body: await redeemBody({ ts: NOW_S - 500 }, { order_id: "bad id" }) }), "EXPIRED");
  assertEquals(s.db.called("find_replay").length, 0, "bad order id");
});

Deno.test("redeem: every edge-level decline is recorded with wallet_svc_log_decline(till, code)", async () => {
  const qr = (await redeemBody()).qr;
  const cases: [string, Record<string, unknown>, H, string][] = [
    ["BAD_QR", { qr: "RVR1:nope", order_total: 450, order_id: "o1" }, {}, "BAD_QR"],
    ["BAD_SIGNATURE", await redeemBody({}, {}, strangerKey), {}, "BAD_SIGNATURE"],
    ["EXPIRED", await redeemBody({ ts: NOW_S - 181 }), {}, "EXPIRED"],
    ["AMOUNT_MISMATCH", { qr, order_total: 451, order_id: "o1" }, {}, "AMOUNT_MISMATCH"],
    ["WALLET_FROZEN (no key)", await redeemBody(), { key_for_verify: () => ({ ok: false, code: "WALLET_FROZEN" }) }, "WALLET_FROZEN"],
    [
      "WALLET_FROZEN (revoked)",
      await redeemBody(),
      { key_for_verify: () => ({ ok: true, public_key_b64: payerKey.publicB64, wallet_id: WID, status: "revoked", wallet_status: "active" }) },
      "WALLET_FROZEN",
    ],
    ["WRONG_EVENT (eid overflow)", await redeemBody({ eid: 2 ** 31 }), {}, "WRONG_EVENT"],
  ];
  for (const [name, body, handlers, code] of cases) {
    const { call, db } = setup(handlers);
    expectDecline(await call("POST", "/payments/redeem", { body }), code, name);
    assertEquals(db.called("log_decline").map((c) => c.args), [{ p_till: TILL, p_code: code }], name);
  }
  // SQL-stage declines are already in decline_log (redeem_decline); the edge does not log them again.
  const { call, db } = setup({ redeem: () => ({ ok: false, status: "DECLINED", code: "INSUFFICIENT_BALANCE" }) });
  expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody() }), "INSUFFICIENT_BALANCE");
  assertEquals(db.called("log_decline").length, 0);
  // Approvals and 400s are not declines.
  const a = setup();
  await a.call("POST", "/payments/redeem", { body: await redeemBody() });
  await a.call("POST", "/payments/redeem", { body: { qr, order_total: 450, order_id: "bad id" } });
  assertEquals(a.db.called("log_decline").length, 0);
});

Deno.test("redeem: a failing decline log never changes the decline response", async () => {
  logs.length = 0;
  for (
    const handler of [
      () => {
        throw new Error("db down");
      },
      () => ({ ok: false, code: "NOT_FOUND" }),
      () => null,
    ]
  ) {
    const { call } = setup({ log_decline: handler });
    expectDecline(await call("POST", "/payments/redeem", { body: await redeemBody({}, {}, strangerKey) }), "BAD_SIGNATURE");
  }
  assert(logs.some((l) => l.includes('"event":"log_decline_failed"')), "failure logged");
  assert(logs.some((l) => l.includes('"event":"log_decline_rejected"')), "rejection logged");
  for (const l of logs) assert(!l.includes("RVR1:") && !l.includes("db down"), `log line: ${l}`);
});

// ---------------------------------------------------------------------------------------------
// Other till routes

Deno.test("tills/sync and tills/payments pass through; limit validated", async () => {
  const { call, db } = setup({
    till_sync: () => ({ ok: true, till: { id: TILL }, menu: [{ id: "m", name: "Beer", price: 300 }], server_time_ms: 9 }),
    till_payments: () => ({ ok: true, payments: [{ payment_id: PAY, amount: 450 }] }),
  });
  let r = await call("GET", "/tills/sync");
  assertEquals(r.body, { till: { id: TILL }, menu: [{ id: "m", name: "Beer", price: 300 }], server_time_ms: 9, ok: true });
  assertEquals(db.called("till_sync")[0].args, { p_till: TILL, p_user: USER });
  r = await call("GET", "/tills/payments");
  assertMatch(r.body, { ok: true, payments: [{ payment_id: PAY, amount: 450 }] });
  assertEquals(db.called("till_payments")[0].args.p_limit, 20);
  for (const q of ["?limit=0", "?limit=101", "?limit=abc", "?limit=5.5", "?limit=-1", "?limit="]) {
    assertEquals((await call("GET", "/tills/payments", { query: q })).status, 400, q);
  }
});

Deno.test("payments/{id}/refund: args, validation and decline mapping", async () => {
  const { call, db } = setup({ reverse_payment: () => ({ ok: true, payment_id: PAY, status: "reversed", balance: 1000 }) });
  let r = await call("POST", `/payments/${PAY}/refund`, { body: { supervisor_pin: "1234", reason: "wrong drink" } });
  assertEquals(r.body, { payment_id: PAY, status: "reversed", balance: 1000, ok: true });
  assertEquals(db.called("reverse_payment")[0].args, { p_till: TILL, p_user: USER, p_payment: PAY, p_pin: "1234", p_reason: "wrong drink" });
  r = await call("POST", `/payments/${PAY}/refund`, { body: { supervisor_pin: "1234" } });
  assertEquals(db.called("reverse_payment")[1].args.p_reason, null);
  for (const body of [{}, { supervisor_pin: 1234 }, { supervisor_pin: "" }, { supervisor_pin: "1".repeat(65) }, { supervisor_pin: "1234", reason: 5 }, { supervisor_pin: "1234", reason: "r".repeat(501) }]) {
    assertEquals((await call("POST", `/payments/${PAY}/refund`, { body })).status, 400, JSON.stringify(body).slice(0, 40));
  }
  assertEquals((await call("POST", `/payments/nope/refund`, { body: { supervisor_pin: "1" } })).status, 400);
  for (const [code, status] of [["PIN_INVALID", 409], ["PIN_LOCKED", 409], ["ALREADY_REVERSED", 409], ["REVERSAL_NOT_ALLOWED", 409], ["NOT_FOUND", 404], ["TILL_NOT_AUTHORISED", 403]] as const) {
    const s = setup({ reverse_payment: () => ({ ok: false, code }) });
    const x = await s.call("POST", `/payments/${PAY}/refund`, { body: { supervisor_pin: "0000" } });
    assertEquals(x.status, status, code);
    assertMatch(x.body, { ok: false, code });
  }
});

Deno.test("wallets/{id}/freeze and unfreeze", async () => {
  const { call, db } = setup({
    freeze_wallet: () => ({ ok: true, status: "frozen" }),
    unfreeze_wallet: () => ({ ok: true, status: "active" }),
  });
  let r = await call("POST", `/wallets/${WID}/freeze`, { body: { reason: "stolen phone" } });
  assertEquals(r.body, { status: "frozen", ok: true });
  assertEquals(db.called("freeze_wallet")[0].args, { p_user: USER, p_wallet: WID, p_reason: "stolen phone" });
  r = await call("POST", `/wallets/${WID}/unfreeze`);
  assertEquals(r.body, { status: "active", ok: true });
  assertEquals(db.called("unfreeze_wallet")[0].args, { p_user: USER, p_wallet: WID, p_reason: null });
  assertEquals((await call("POST", `/wallets/xyz/freeze`, { body: {} })).status, 400);
  for (const [code, status] of [["FORBIDDEN", 403], ["NOT_FOUND", 404]] as const) {
    const s = setup({ freeze_wallet: () => ({ ok: false, code }) });
    assertEquals((await s.call("POST", `/wallets/${WID}/freeze`, { body: {} })).status, status, code);
  }
});

Deno.test("events/{eid}/settlement and close", async () => {
  const { call, db } = setup({
    settlement: () => ({ ok: true, eid: 4, fee_bps: 0, organizers: [], totals: {}, forfeited_total: 0 }),
    close_event: () => ({ ok: true, purses_closed: 2, forfeited_total: 300, already_closed: false }),
  });
  let r = await call("GET", "/events/4/settlement");
  assertMatch(r.body, { ok: true, eid: 4, fee_bps: 0 });
  assertEquals(db.called("settlement")[0].args, { p_user: USER, p_eid: 4 });
  r = await call("POST", "/events/4/close", { body: { force: true } });
  assertMatch(r.body, { ok: true, purses_closed: 2, forfeited_total: 300 });
  assertEquals(db.called("close_event")[0].args, { p_user: USER, p_eid: 4, p_force: true });
  await call("POST", "/events/4/close");
  assertEquals(db.called("close_event")[1].args.p_force, false);
  for (const p of ["/events/0/settlement", "/events/abc/settlement", "/events/04/settlement", "/events/99999999999/settlement"]) {
    assertEquals((await call("GET", p)).status, 400, p);
  }
  assertEquals((await call("POST", "/events/4/close", { body: { force: "yes" } })).status, 400);
  for (const [code, status] of [["FORBIDDEN", 403], ["BAD_REQUEST", 400], ["NOT_FOUND", 404]] as const) {
    const s = setup({ close_event: () => ({ ok: false, code }), settlement: () => ({ ok: false, code }) });
    assertEquals((await s.call("POST", "/events/4/close", { body: {} })).status, status, code);
    assertEquals((await s.call("GET", "/events/4/settlement")).status, status, code);
  }
});
