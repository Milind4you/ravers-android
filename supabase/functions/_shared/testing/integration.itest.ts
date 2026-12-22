// INTEGRATION tests: the real wallet / till / gateway-webhook handlers against the real SQL on
// LOCAL Postgres (fresh database wallet_edge_test), with real P-256 keys (WebCrypto), real QRs
// (qr.ts) and real till request signatures. Covers the owner's acceptance list for the online flow.
//
//   cd supabase/functions && deno task test:integration
//
// Needs the local Postgres test server (default 127.0.0.1:54329, user postgres); see psql_db.ts.

import { handle as tillHandle } from "../../till/handler.ts";
import { handle as walletHandle } from "../../wallet/handler.ts";
import { handle as webhookHandle } from "../../gateway-webhook/handler.ts";
import { hmacSha256Hex } from "../gateway.ts";
import { ORDER_EXPIRY_MS } from "../cashfree.ts";
import type { Deps } from "../http.ts";
import { setLogSink } from "../http.ts";
import { decodeQr, encodeQr } from "../qr.ts";
import { assert, assertEquals, assertMatch } from "./assert.ts";
import { TestKey } from "./crypto.ts";
import { bodyOf, FakeAuth, makeReq, makeTillReq, rawBody } from "./fake.ts";
import { setupTestDatabase } from "./pg_setup.ts";
import { PsqlDb } from "./psql_db.ts";

const logLines: string[] = [];
setLogSink((_l, line) => logLines.push(line));

const ORGANIZER = "0e000000-0000-4000-8000-0000000000a1";
const CASHIER = "0e000000-0000-4000-8000-0000000000c1";
const OUTSIDER = "0e000000-0000-4000-8000-0000000000f1";
const ADMIN = "0e000000-0000-4000-8000-0000000000d1";
const BAR = "0e000000-0000-4000-8000-0000000000b1";
const payerId = (i: number) => `0e000000-0000-4000-8000-0000000001${String(i).padStart(2, "0")}`;
const WEBHOOK_SECRET = "itest-webhook-secret";

type Res = { status: number; body: Record<string, unknown> };

interface Payer {
  id: string;
  token: string;
  key: TestKey;
  kid: number;
  wid: string;
  ctr: number;
}

interface Till {
  id: string;
  key: TestKey;
  token: string;
}

Deno.test({
  name: "integration: online flow against local Postgres",
  sanitizeResources: false,
  sanitizeOps: false,
  async fn(t) {
    const cfg = await setupTestDatabase();
    const db = new PsqlDb(cfg);
    const auth = new FakeAuth().add("tok-organizer", ORGANIZER).add("tok-cashier", CASHIER).add("tok-outsider", OUTSIDER).add("tok-admin", ADMIN);
    for (let i = 1; i <= 15; i++) auth.add(`tok-payer-${i}`, payerId(i));
    const env = { GATEWAY_MODE: "dummy", GATEWAY_WEBHOOK_SECRET: WEBHOOK_SECRET };
    const deps: Deps = { db, auth, env, now: () => Date.now() };
    const nowS = () => Math.floor(Date.now() / 1000);
    const EID = Number(await db.query("select eid from wallet.events where event_ref = 'evt-edge-live'"));

    // ---- helpers --------------------------------------------------------------------------------
    const res = async (r: Response): Promise<Res> => ({ status: r.status, body: await bodyOf(r) });
    const wallet = async (token: string, method: string, path: string, body?: unknown, d: Deps = deps) =>
      res(await walletHandle(makeReq("wallet", method, path, { token, body }), d));
    const till = async (tl: Till, method: string, path: string, body?: unknown, d: Deps = deps) =>
      res(await tillHandle(await makeTillReq("till", method, path, tl.key, tl.id, nowS(), { token: tl.token, body }), d));
    const sql = (q: string, vars: Record<string, string> = {}) => db.query(q, vars);
    const balance = async (p: Payer) =>
      Number(await sql("select coalesce(sum(remaining), 0) from wallet.lots where wallet_id = :'w'::uuid and status = 'open'", { w: p.wid }));
    const paymentRows = async (p: Payer) =>
      Number(await sql("select count(*) from wallet.payments where wallet_id = :'w'::uuid", { w: p.wid }));
    const redeemOf = (tl: Till, qr: string, orderTotal: number, orderId: string, d: Deps = deps) =>
      till(tl, "POST", "/payments/redeem", { qr, order_total: orderTotal, order_id: orderId }, d);
    /** QR as the payer app builds it: ts from the server-corrected clock. */
    const qrFor = (p: Payer, amt: number, ts = nowS() - 2) => p.key.qr({ eid: EID, wid: p.wid, kid: p.kid, ctr: ++p.ctr, amt, ts });

    async function registerTill(token: string, user: string, device: string, eid = EID, vendor = BAR): Promise<Till> {
      const key = await TestKey.generate();
      const ts = nowS();
      const r = await res(
        await tillHandle(
          makeReq("till", "POST", "/tills/register", {
            token,
            body: {
              eid,
              vendor_id: vendor,
              device_id: device,
              public_key: key.publicB64,
              ts,
              pop_sig: await key.signB64(`RVRTILL1|${user}|${device}|${ts}`),
            },
          }),
          deps,
        ),
      );
      assertEquals(r.status, 200, `register till ${device}: ${JSON.stringify(r.body)}`);
      return { id: r.body.till_id as string, key, token };
    }

    async function newPayer(i: number, topup = 0): Promise<Payer> {
      const key = await TestKey.generate();
      const id = payerId(i);
      const token = `tok-payer-${i}`;
      const ts = nowS();
      const r = await wallet(token, "POST", "/wallet/keys", {
        public_key: key.publicB64,
        platform: "android",
        ts,
        pop_sig: await key.signB64(`RVRKEY1|${id}|${ts}`),
      });
      assertEquals(r.status, 200, `register key payer ${i}: ${JSON.stringify(r.body)}`);
      const p: Payer = { id, token, key, kid: r.body.kid as number, wid: r.body.wallet_id as string, ctr: 0 };
      if (topup > 0) await topUp(p, topup);
      return p;
    }

    async function topUp(p: Payer, amount: number): Promise<number> {
      const c = await wallet(p.token, "POST", "/wallet/topups", { eid: EID, amount });
      assertEquals(c.status, 200, `create topup: ${JSON.stringify(c.body)}`);
      const done = await wallet(p.token, "POST", `/wallet/topups/${c.body.topup_id}/complete`);
      assertEquals(done.status, 200, `complete topup: ${JSON.stringify(done.body)}`);
      assertEquals(done.body.status, "credited");
      return done.body.balance as number;
    }

    function expectDeclined(r: Res, code: string, msg = code) {
      assertEquals(r.status, 200, `${msg}: ${JSON.stringify(r.body)}`);
      assertMatch(r.body, { ok: true, status: "DECLINED", code }, msg);
      assert(typeof r.body.message === "string" && r.body.message.length > 0, `${msg}: message`);
    }

    // ---- fixtures -------------------------------------------------------------------------------
    const tills: Till[] = [];
    for (let i = 1; i <= 6; i++) tills.push(await registerTill("tok-organizer", ORGANIZER, `edge-till-${i}`));
    const [T1, T2] = tills;
    const cashierTill = await registerTill("tok-cashier", CASHIER, "edge-cashier-till");

    await t.step("flag off: a user outside the beta list gets 403 WALLET_DISABLED", async () => {
      const r = await wallet("tok-outsider", "GET", "/wallet");
      assertEquals(r.status, 403);
      assertMatch(r.body, { ok: false, code: "WALLET_DISABLED" });
      const r2 = await wallet("tok-payer-1", "GET", "/wallet");
      assertEquals(r2.status, 200, "beta user sees the wallet");
      assertMatch(r2.body, { ok: true, wallet_id: null, balance: 0, lots: [] });
    });

    let A: Payer;
    await t.step("top-up via dummy create + complete (and complete again is idempotent)", async () => {
      A = await newPayer(1);
      const c = await wallet(A.token, "POST", "/wallet/topups", { amount: 1000 });
      assertMatch(c.body, { ok: true, gateway: "dummy" });
      const order = (c.body.checkout as { order_id: string }).order_id;
      assert(order.startsWith("dummy_order_"));
      const first = await wallet(A.token, "POST", `/wallet/topups/${c.body.topup_id}/complete`);
      assertEquals(first.body, { status: "credited", balance: 1000, ok: true });
      const again = await wallet(A.token, "POST", `/wallet/topups/${c.body.topup_id}/complete`);
      assertEquals(again.body, { status: "already_credited", balance: 1000, ok: true });
      const other = await wallet("tok-payer-2", "POST", `/wallet/topups/${c.body.topup_id}/complete`);
      assertEquals(other.status, 404, "another user cannot complete it");
      assertEquals(await balance(A), 1000);
      const tooSmall = await wallet(A.token, "POST", "/wallet/topups", { amount: 99 });
      assertEquals(tooSmall.status, 409);
      assertMatch(tooSmall.body, { code: "TOPUP_INVALID" });
    });

    let paidQr = "";
    let paidId = "";
    await t.step("pay 450 end to end: APPROVED with the new balance", async () => {
      paidQr = await qrFor(A, 450);
      const r = await redeemOf(T1, paidQr, 450, "order-450");
      assertEquals(r.status, 200, JSON.stringify(r.body));
      assertMatch(r.body, { ok: true, status: "APPROVED", amount: 450, balance: 550, replay: false, message: "Payment approved" });
      paidId = r.body.payment_id as string;
      assertEquals(await balance(A), 550);
      const w = await wallet(A.token, "GET", "/wallet");
      assertEquals(w.body.balance, 550);
      assert(!("purses" in w.body), "no purses in the universal wallet");
      const hist = w.body.history as Record<string, unknown>[];
      const row = hist.find((h) => h.type === "payment" && h.id === paidId);
      assert(row, "history shows the payment");
      // CONTRACT section 6: payment rows carry (kid, ctr) so the app can match pending local payments.
      assertEquals([row.kid, row.ctr], [A.kid, A.ctr], "history payment kid/ctr");
      assert(hist.filter((h) => h.type !== "payment").every((h) => !("kid" in h) && !("ctr" in h)), "only payment rows carry kid/ctr");
    });

    await t.step("same QR twice at the same till + order: replay 'Already paid', ONE debit", async () => {
      const r = await redeemOf(T1, paidQr, 450, "order-450");
      assertMatch(r.body, { ok: true, status: "APPROVED", payment_id: paidId, balance: 550, replay: true, message: "Already paid ✓" });
      assertEquals(await balance(A), 550);
      assertEquals(await paymentRows(A), 1);
    });

    await t.step("same QR at a second till: CODE_USED, nothing debited", async () => {
      expectDeclined(await redeemOf(T2, paidQr, 450, "order-450"), "CODE_USED");
      expectDeclined(await redeemOf(T2, paidQr, 450, "other-order"), "CODE_USED", "different order too");
      expectDeclined(await redeemOf(T1, paidQr, 450, "order-451"), "CODE_USED", "same till, new order");
      assertEquals(await balance(A), 550);
      assertEquals(await paymentRows(A), 1);
    });

    await t.step("till total 450 with a QR signed for 45: AMOUNT_MISMATCH, nothing debited", async () => {
      const qr = await qrFor(A, 45);
      expectDeclined(await redeemOf(T1, qr, 450, "order-mismatch"), "AMOUNT_MISMATCH");
      assertEquals(await balance(A), 550);
      assertEquals(await paymentRows(A), 1);
    });

    await t.step("QR older than 3 minutes: EXPIRED, nothing debited", async () => {
      expectDeclined(await redeemOf(T1, await qrFor(A, 100, nowS() - 181), 100, "order-old"), "EXPIRED");
      assertEquals(await balance(A), 550);
    });

    await t.step("tampered QR: BAD_SIGNATURE, nothing debited", async () => {
      const d = decodeQr(await qrFor(A, 450));
      const forged = encodeQr({ v: 1, eid: d.eid, wid: d.wid, kid: d.kid, ctr: d.ctr, amt: 45, ts: d.ts }, d.sig);
      expectDeclined(await redeemOf(T1, forged, 45, "order-forged"), "BAD_SIGNATURE");
      // A QR "signed" by another key for A's kid.
      const thief = await TestKey.generate();
      const stolen = await thief.qr({ eid: EID, wid: A.wid, kid: A.kid, ctr: ++A.ctr, amt: 100, ts: nowS() });
      expectDeclined(await redeemOf(T1, stolen, 100, "order-thief"), "BAD_SIGNATURE");
      expectDeclined(await redeemOf(T1, "RVR1:NOT-A-CODE", 100, "order-junk"), "BAD_QR");
      assertEquals(await balance(A), 550);
      assertEquals(await paymentRows(A), 1);
    });

    await t.step("payer phone clock 10 min off, ts from the server offset: APPROVED", async () => {
      const E = await newPayer(5, 500);
      const phoneNow = nowS() + 600; // phone clock is 10 minutes fast
      const serverOffset = nowS() - phoneNow; // learned from server_time_ms at the last sync
      const corrected = await qrFor(E, 200, phoneNow + serverOffset - 3);
      const r = await redeemOf(T1, corrected, 200, "order-skew");
      assertMatch(r.body, { ok: true, status: "APPROVED", balance: 300 }, JSON.stringify(r.body));
      // Without the correction the same phone would make an unusable code.
      expectDeclined(await redeemOf(T1, await qrFor(E, 200, phoneNow), 200, "order-skew-raw"), "EXPIRED");
      assertEquals(await balance(E), 300);
    });

    await t.step("50 parallel redeems against a balance of 1000 never go below zero", async () => {
      const B = await newPayer(2, 1000);
      const qrs = await Promise.all(Array.from({ length: 50 }, () => qrFor(B, 30)));
      const results = await Promise.all(qrs.map((qr, i) => redeemOf(tills[i % 5], qr, 30, `par-${i}`)));
      const approved = results.filter((r) => r.body.status === "APPROVED");
      const insufficient = results.filter((r) => r.body.code === "INSUFFICIENT_BALANCE");
      assertEquals(results.filter((r) => r.status !== 200).length, 0, "all 200");
      assertEquals(approved.length, 33, "floor(1000 / 30) approvals");
      assertEquals(insufficient.length, 17);
      assert(approved.every((r) => (r.body.balance as number) >= 0), "no negative balance reported");
      assertEquals(new Set(approved.map((r) => r.body.balance)).size, 33, "each approval saw a distinct balance");
      assertEquals(await balance(B), 10);
      assertEquals(await sql("select count(*) || '|' || sum(amount) from wallet.payments where wallet_id = :'w'::uuid", { w: B.wid }), "33|990");
    });

    await t.step("network drop after commit: retry with the same QR + order returns the original approval", async () => {
      const C = await newPayer(3, 1000);
      const qr = await qrFor(C, 250);
      // The redeem commits, then the connection drops before the response arrives.
      const dropping: Deps = {
        ...deps,
        db: {
          async rpc(name, args) {
            const out = await db.rpc(name, args);
            if (name === "redeem") throw new Error("connection reset after commit");
            return out;
          },
        },
      };
      const lost = await redeemOf(T3(), qr, 250, "order-drop", dropping);
      assertEquals(lost.status, 500);
      assertEquals(lost.body, { ok: false, code: "INTERNAL", message: "Something went wrong" });
      assertEquals(await balance(C), 750, "the debit committed");
      const retry = await redeemOf(T3(), qr, 250, "order-drop");
      const pid = await sql("select id from wallet.payments where wallet_id = :'w'::uuid", { w: C.wid });
      assertMatch(retry.body, { ok: true, status: "APPROVED", payment_id: pid, amount: 250, balance: 750, replay: true });
      assertEquals(await balance(C), 750, "still one debit");
      assertEquals(await paymentRows(C), 1);
    });
    function T3() {
      return tills[2];
    }

    await t.step("frozen wallet: declined at once (and still after unfreeze: keys stay revoked)", async () => {
      const D = await newPayer(4, 500);
      const qr = await qrFor(D, 100);
      // Hostile text reaches SQL as a literal (psql variables), stored verbatim.
      const reason = `it's "stolen" \\x41 :'a0' $$; drop table wallet.wallets; --`;
      const f = await till(T1, "POST", `/wallets/${D.wid}/freeze`, { reason });
      assertEquals(f.body, { status: "frozen", ok: true });
      assertEquals(await sql("select frozen_reason from wallet.wallets where id = :'w'::uuid", { w: D.wid }), reason);
      expectDeclined(await redeemOf(T1, qr, 100, "order-frozen"), "WALLET_FROZEN");
      const cashierFreeze = await till(cashierTill, "POST", `/wallets/${D.wid}/unfreeze`, {});
      assertEquals(cashierFreeze.status, 403, "a cashier may not unfreeze");
      const u = await till(T1, "POST", `/wallets/${D.wid}/unfreeze`, { reason: "found" });
      assertEquals(u.body, { status: "active", ok: true });
      expectDeclined(await redeemOf(T1, await qrFor(D, 100), 100, "order-frozen-2"), "WALLET_FROZEN");
      assertEquals(await balance(D), 500);
      assertEquals(await paymentRows(D), 0);
    });

    await t.step("reversed payment rescanned: ALREADY_REVERSED", async () => {
      const F = await newPayer(6, 1000);
      const qr = await qrFor(F, 300);
      const paid = await redeemOf(cashierTill, qr, 300, "order-rev");
      assertMatch(paid.body, { status: "APPROVED", balance: 700 });
      const wrongPin = await till(cashierTill, "POST", `/payments/${paid.body.payment_id}/refund`, { supervisor_pin: "0000", reason: "x" });
      assertEquals(wrongPin.status, 409);
      assertMatch(wrongPin.body, { ok: false, code: "PIN_INVALID" });
      const ref = await till(cashierTill, "POST", `/payments/${paid.body.payment_id}/refund`, { supervisor_pin: "1234", reason: "wrong drink" });
      assertMatch(ref.body, { ok: true, payment_id: paid.body.payment_id, status: "reversed", balance: 1000 });
      const again = await till(cashierTill, "POST", `/payments/${paid.body.payment_id}/refund`, { supervisor_pin: "1234" });
      assertEquals(again.status, 409);
      assertMatch(again.body, { code: "ALREADY_REVERSED" });
      expectDeclined(await redeemOf(cashierTill, qr, 300, "order-rev"), "ALREADY_REVERSED");
      assertEquals(await balance(F), 1000);
      const list = await till(cashierTill, "GET", "/tills/payments");
      const row = (list.body.payments as Record<string, unknown>[]).find((x) => x.payment_id === paid.body.payment_id);
      assertMatch(row, { status: "reversed", order_id: "order-rev", amount: 300 });
      assert(!("wallet_id" in (row as object)), "staff role does not see wallet ids");
    });

    await t.step("top-up via webhook: bad HMAC 401, good HMAC credits, replay idempotent", async () => {
      const G = await newPayer(7);
      const c = await wallet(G.token, "POST", "/wallet/topups", { amount: 800 });
      const orderId = (c.body.checkout as { order_id: string }).order_id;
      const evt = rawBody({ event: "payment.captured", order_id: orderId, payment_id: "gw_pay_777", amount: 800 });
      const hook = async (sig: string) =>
        res(await webhookHandle(new Request("http://edge.local/functions/v1/gateway-webhook", { method: "POST", body: new Uint8Array(evt), headers: { "x-gateway-signature": sig } }), deps));
      const bad = await hook(await hmacSha256Hex("wrong-secret", evt));
      assertEquals(bad.status, 401);
      assertEquals(await sql("select status from wallet.topups where gateway_order_id = :'o'", { o: orderId }), "created");
      const good = await hook(await hmacSha256Hex(WEBHOOK_SECRET, evt));
      assertEquals(good.body, { status: "paid", replay: false, ok: true });
      assertEquals(await balance(G), 800);
      const replay = await hook(await hmacSha256Hex(WEBHOOK_SECRET, evt));
      assertEquals(replay.body, { status: "paid", replay: true, ok: true });
      assertEquals(await balance(G), 800, "credited once");
      assertEquals(await sql("select status || '/' || outcome from wallet.gateway_orders where gateway_order_id = :'o'", { o: orderId }), "paid/paid");
      const wrongAmt = rawBody({ event: "payment.captured", order_id: orderId, payment_id: "gw_pay_778", amount: 801 });
      const r = await res(
        await webhookHandle(
          new Request("http://edge.local/gateway-webhook", { method: "POST", body: new Uint8Array(wrongAmt), headers: { "x-gateway-signature": await hmacSha256Hex(WEBHOOK_SECRET, wrongAmt) } }),
          deps,
        ),
      );
      // a wrong amount is refused for good (200, so the gateway stops retrying) and alerted
      assertEquals(r.status, 200);
      assertEquals(r.body, { status: "refused", code: "AMOUNT_MISMATCH", ok: true });
      assertEquals(await sql("select count(*) from wallet.alerts where kind = 'gateway_amount_mismatch' and detail->>'payment_id' = 'gw_pay_778'"), "1");
      assertEquals(await balance(G), 800);
    });

    await t.step("till signature and staff checks against the real till rows", async () => {
      const impostor: Till = { ...T1, key: await TestKey.generate() };
      const r = await till(impostor, "GET", "/tills/sync");
      assertEquals(r.status, 401);
      const notStaff: Till = { ...T1, token: "tok-payer-1" };
      const r2 = await till(notStaff, "GET", "/tills/sync");
      assertEquals(r2.status, 403);
      assertMatch(r2.body, { code: "TILL_NOT_AUTHORISED" });
      const sync = await till(T1, "GET", "/tills/sync");
      assertMatch(sync.body, { ok: true, role: "organizer" });
      assertEquals((sync.body.menu as unknown[]).length, 2);
      const s = await till(T1, "GET", `/events/${EID}/settlement`);
      assertMatch(s.body, { ok: true, eid: EID, fee_bps: 0 });
    });

    // ---- CONTRACT section 6 and the edge review --------------------------------------------------

    await t.step("pay at two events from one load (eid 0 and the till's own eid; another event's eid -> WRONG_EVENT)", async () => {
      await sql(`insert into wallet.events (event_ref, name, starts_at, ends_at)
                 values ('evt-edge-two', 'EDGE TWO', now() - interval '1 hour', now() + interval '6 hours')`);
      const EID2 = Number(await sql("select eid from wallet.events where event_ref = 'evt-edge-two'"));
      const BAR2 = "0e000000-0000-4000-8000-0000000000b3";
      await sql(`insert into wallet.vendors (id, eid, organizer_id, name)
                 values (:'v'::uuid, :'e'::int, '0e000000-0000-4000-8000-00000000000a', 'Edge Bar Two')`, { v: BAR2, e: String(EID2) });
      await sql(`insert into wallet.staff (user_id, eid, role, organizer_id, vendor_id)
                 values (:'u'::uuid, :'e'::int, 'organizer', '0e000000-0000-4000-8000-00000000000a', null)`, { u: ORGANIZER, e: String(EID2) });
      const TE2 = await registerTill("tok-organizer", ORGANIZER, "edge-till-event2", EID2, BAR2);
      const P = await newPayer(13, 1000); // one load, no event chosen
      // Event 1 till, signed eid = its own event.
      let r = await redeemOf(T1, await P.key.qr({ eid: EID, wid: P.wid, kid: P.kid, ctr: ++P.ctr, amt: 300, ts: nowS() - 2 }), 300, "two-ev-1");
      assertMatch(r.body, { ok: true, status: "APPROVED", balance: 700 });
      // Event 2 till, signed eid 0 (any event).
      r = await redeemOf(TE2, await P.key.qr({ eid: 0, wid: P.wid, kid: P.kid, ctr: ++P.ctr, amt: 200, ts: nowS() - 2 }), 200, "two-ev-2");
      assertMatch(r.body, { ok: true, status: "APPROVED", balance: 500 });
      // Eid 0 at the event 1 till as well.
      r = await redeemOf(T1, await P.key.qr({ eid: 0, wid: P.wid, kid: P.kid, ctr: ++P.ctr, amt: 100, ts: nowS() - 2 }), 100, "two-ev-3");
      assertMatch(r.body, { ok: true, status: "APPROVED", balance: 400 });
      // Event 1's eid at the event 2 till: WRONG_EVENT, nothing debited.
      expectDeclined(
        await redeemOf(TE2, await P.key.qr({ eid: EID, wid: P.wid, kid: P.kid, ctr: ++P.ctr, amt: 50, ts: nowS() - 2 }), 50, "two-ev-4"),
        "WRONG_EVENT",
      );
      // Not enough tokens still declines at a till.
      expectDeclined(
        await redeemOf(TE2, await P.key.qr({ eid: 0, wid: P.wid, kid: P.kid, ctr: ++P.ctr, amt: 900, ts: nowS() - 2 }), 900, "two-ev-5"),
        "INSUFFICIENT_BALANCE",
      );
      assertEquals(await balance(P), 400);
    });

    await t.step("signed eid beyond int4: 200 DECLINED WRONG_EVENT (not 500), recorded in decline_log", async () => {
      const before = await balance(A);
      const qr = await A.key.qr({ eid: 2 ** 31, wid: A.wid, kid: A.kid, ctr: ++A.ctr, amt: 10, ts: nowS() });
      const r = await redeemOf(T2, qr, 10, "order-eid-overflow");
      expectDeclined(r, "WRONG_EVENT");
      assertEquals(await balance(A), before);
      assertEquals(await sql("select count(*) from wallet_private.decline_log where till_id = :'t'::uuid and code = 'WRONG_EVENT'", { t: T2.id }), "1");
      assert(!logLines.some((l) => l.includes("out of range")), "no SQL range error");
    });

    await t.step("QR window comes from wallet.app_config (env is only a fallback)", async () => {
      const H = await newPayer(8, 1000);
      const envDeps: Deps = { ...deps, env: { ...env, QR_MAX_AGE_S: "10", QR_MAX_FUTURE_S: "0" } };
      // app_config says 180 s: a 60 s old code is fine even though env says 10.
      assertMatch((await redeemOf(T1, await qrFor(H, 100, nowS() - 60), 100, "order-win-1", envDeps)).body, { status: "APPROVED" });
      await sql("update wallet.app_config set value = '30'::jsonb where key = 'qr_max_age_s'");
      try {
        expectDeclined(await redeemOf(T1, await qrFor(H, 100, nowS() - 60), 100, "order-win-2"), "EXPIRED", "app_config 30 s");
        assertMatch((await redeemOf(T1, await qrFor(H, 100, nowS() - 20), 100, "order-win-3")).body, { status: "APPROVED" });
      } finally {
        await sql("update wallet.app_config set value = '180'::jsonb where key = 'qr_max_age_s'");
      }
      assertEquals(await balance(H), 800);
    });

    await t.step("network drop after commit, retried AFTER the QR window: original approval, one debit", async () => {
      const I = await newPayer(9, 1000);
      const qr = await qrFor(I, 250, nowS() - 175);
      const dropping: Deps = {
        ...deps,
        db: {
          async rpc(name, args) {
            const out = await db.rpc(name, args);
            if (name === "redeem") throw new Error("connection reset after commit");
            return out;
          },
        },
      };
      assertEquals((await redeemOf(T3(), qr, 250, "order-late", dropping)).status, 500);
      assertEquals(await balance(I), 750, "the debit committed");
      const later: Deps = { ...deps, now: () => Date.now() + 30_000 }; // the QR is now ~205 s old
      const retry = await redeemOf(T3(), qr, 250, "order-late", later);
      const pid = await sql("select id from wallet.payments where wallet_id = :'w'::uuid", { w: I.wid });
      assertMatch(retry.body, { ok: true, status: "APPROVED", payment_id: pid, amount: 250, balance: 750, replay: true, message: "Already paid ✓" });
      // The same stale code for a NEW order is still expired, and nothing more is debited.
      expectDeclined(await redeemOf(T3(), qr, 250, "order-late-2", later), "EXPIRED");
      expectDeclined(await redeemOf(T2, qr, 250, "order-late", later), "EXPIRED", "another till is not a replay");
      assertEquals(await balance(I), 750);
      assertEquals(await paymentRows(I), 1);
    });

    await t.step("wallet frozen after commit: the retry gets the original approval; anything else WALLET_FROZEN", async () => {
      const J = await newPayer(10, 1000);
      const qr = await qrFor(J, 300);
      const paid = await redeemOf(T1, qr, 300, "order-fz");
      assertMatch(paid.body, { status: "APPROVED", balance: 700, replay: false });
      assertEquals((await till(T1, "POST", `/wallets/${J.wid}/freeze`, { reason: "reported stolen" })).status, 200);
      const retry = await redeemOf(T1, qr, 300, "order-fz");
      assertMatch(retry.body, { ok: true, status: "APPROVED", payment_id: paid.body.payment_id, balance: 700, replay: true });
      expectDeclined(await redeemOf(T2, qr, 300, "order-fz"), "WALLET_FROZEN", "other till");
      expectDeclined(await redeemOf(T1, qr, 300, "order-fz-2"), "WALLET_FROZEN", "other order");
      expectDeclined(await redeemOf(T1, await qrFor(J, 300), 300, "order-fz-3"), "WALLET_FROZEN", "new code");
      assertEquals(await balance(J), 700);
      assertEquals(await paymentRows(J), 1);
    });

    await t.step("a replay is only 'Already paid' for the same signed amount and the same order total", async () => {
      const K = await newPayer(11, 1000);
      const qr = await qrFor(K, 300);
      const ctr = K.ctr;
      const paid = await redeemOf(T1, qr, 300, "order-amt");
      assertMatch(paid.body, { status: "APPROVED", balance: 700, replay: false });
      const later: Deps = { ...deps, now: () => Date.now() + 300_000 }; // the QR is now ~5 min old
      // The cashier added items (same order id, total 999) and rescanned the old QR after the window.
      expectDeclined(await redeemOf(T1, qr, 999, "order-amt", later), "AMOUNT_MISMATCH", "late, total changed");
      expectDeclined(await redeemOf(T1, qr, 999, "order-amt"), "AMOUNT_MISMATCH", "in window, total changed");
      // The unchanged retry still gets its original approval.
      assertMatch((await redeemOf(T1, qr, 300, "order-amt", later)).body, { status: "APPROVED", payment_id: paid.body.payment_id, amount: 300, replay: true });
      // A (kid, ctr) re-signed with another amount (a payer bug) is CODE_USED, in and after the window.
      const reused = await K.key.qr({ eid: EID, wid: K.wid, kid: K.kid, ctr, amt: 999, ts: nowS() - 2 });
      expectDeclined(await redeemOf(T1, reused, 999, "order-amt"), "CODE_USED", "SQL step 6");
      expectDeclined(await redeemOf(T1, reused, 999, "order-amt", later), "CODE_USED", "find_replay");
      assertEquals(await balance(K), 700);
      assertEquals(await paymentRows(K), 1);
    });

    await t.step("wallet frozen between key_for_verify and redeem: the retry keeps its original approval", async () => {
      const L = await newPayer(12, 1000);
      const qr = await qrFor(L, 200);
      const paid = await redeemOf(T1, qr, 200, "order-race");
      assertMatch(paid.body, { status: "APPROVED", balance: 800, replay: false });
      const rpcNames: string[] = [];
      const racing: Deps = {
        ...deps,
        db: {
          async rpc(name, args) {
            rpcNames.push(name);
            const out = await db.rpc(name, args);
            if (name === "key_for_verify") {
              // The freeze lands after the edge saw an active key, before SQL redeem runs.
              const f = await db.rpc("freeze_wallet", { p_user: ORGANIZER, p_wallet: L.wid, p_reason: "race" });
              assertMatch(f, { ok: true, status: "frozen" });
            }
            return out;
          },
        },
      };
      const retry = await redeemOf(T1, qr, 200, "order-race", racing);
      assertMatch(retry.body, { ok: true, status: "APPROVED", payment_id: paid.body.payment_id, amount: 200, balance: 800, replay: true });
      assertEquals(rpcNames.filter((n) => n !== "flags_for" && n !== "till_context"), ["key_for_verify", "redeem", "find_replay"]);
      // Without a committed payment the race is still WALLET_FROZEN.
      await sql("update wallet.wallets set status = 'active' where id = :'w'::uuid", { w: L.wid });
      await sql("update wallet.device_keys set status = 'active' where kid = :'k'::bigint", { k: String(L.kid) });
      expectDeclined(await redeemOf(T1, await qrFor(L, 200), 200, "order-race-2", racing), "WALLET_FROZEN", "new order");
      assertEquals(await balance(L), 800);
      assertEquals(await paymentRows(L), 1);
    });

    await t.step("QR window: the largest app_config value is honoured; beyond the bound is null (fallback)", async () => {
      const kid = Number(await sql("select kid from wallet.device_keys order by kid limit 1"));
      try {
        await sql("update wallet.app_config set value = '999999'::jsonb where key = 'qr_max_age_s'");
        assertMatch(await db.rpc("key_for_verify", { p_kid: kid }), { ok: true, qr_max_age_s: 999999 });
        await sql("update wallet.app_config set value = '1000000'::jsonb where key = 'qr_max_age_s'");
        assertMatch(await db.rpc("key_for_verify", { p_kid: kid }), { ok: true, qr_max_age_s: null });
      } finally {
        await sql("update wallet.app_config set value = '180'::jsonb where key = 'qr_max_age_s'");
      }
    });

    await t.step("edge declines reach decline_log and the per-till burst alert", async () => {
      // Earlier steps declined at the edge on T1: BAD_QR, BAD_SIGNATURE, EXPIRED, AMOUNT_MISMATCH, WALLET_FROZEN.
      const codes = (await sql("select string_agg(distinct code, ',' order by code) from wallet_private.decline_log where till_id = :'t'::uuid", { t: T1.id })).split(",");
      for (const c of ["AMOUNT_MISMATCH", "BAD_QR", "BAD_SIGNATURE", "EXPIRED", "WALLET_FROZEN"]) assert(codes.includes(c), `T1 decline_log has ${c}: ${codes}`);
      // 11 forged codes at one till within a minute -> one till_decline_burst alert.
      const T6 = tills[5];
      const sec = new Date().getUTCSeconds();
      if (sec >= 55) await new Promise((r) => setTimeout(r, (61 - sec) * 1000)); // stay inside one minute
      const thief = await TestKey.generate();
      const forged = await Promise.all(Array.from({ length: 11 }, (_, i) => thief.qr({ eid: EID, wid: A.wid, kid: A.kid, ctr: 900 + i, amt: 10, ts: nowS() })));
      const results = await Promise.all(forged.map((qr, i) => redeemOf(T6, qr, 10, `forged-${i}`)));
      for (const r of results) expectDeclined(r, "BAD_SIGNATURE");
      assertEquals(await sql("select count(*) from wallet_private.decline_log where till_id = :'t'::uuid and code = 'BAD_SIGNATURE'", { t: T6.id }), "11");
      assertEquals(await sql("select count(*) from wallet.alerts where kind = 'till_decline_burst' and subject = :'t'", { t: T6.id }), "1");
    });

    await t.step("register_till takeover guard: a cashier cannot take over the organizer's device", async () => {
      const key = await TestKey.generate();
      const ts = nowS();
      const r = await res(
        await tillHandle(
          makeReq("till", "POST", "/tills/register", {
            token: "tok-cashier",
            body: { eid: EID, vendor_id: BAR, device_id: "edge-till-1", public_key: key.publicB64, ts, pop_sig: await key.signB64(`RVRTILL1|${CASHIER}|edge-till-1|${ts}`) },
          }),
          deps,
        ),
      );
      assertEquals(r.status, 403, JSON.stringify(r.body));
      assertMatch(r.body, { ok: false, code: "TILL_NOT_AUTHORISED" });
      assertEquals(await sql("select registered_by from wallet.tills where id = :'t'::uuid", { t: T1.id }), ORGANIZER);
      assertEquals((await till(T1, "GET", "/tills/sync")).status, 200, "the organizer's till still works");
      assertEquals((await till({ ...T1, key, token: "tok-cashier" }, "GET", "/tills/sync")).status, 401, "the cashier's key is not the till's");
      // The registrant itself may re-register (key rotation): same till id, old key stops working.
      const T6 = tills[5];
      const rotated = await registerTill("tok-organizer", ORGANIZER, "edge-till-6");
      assertEquals(rotated.id, T6.id);
      assertEquals((await till(T6, "GET", "/tills/sync")).status, 401, "old key");
      assertEquals((await till(rotated, "GET", "/tills/sync")).status, 200, "new key");
    });

    await t.step("admin Receive Tokens: payer -300, admin unchanged, one QR charged once anywhere", async () => {
      const R = await newPayer(14, 1000);
      const adminBalance = async () =>
        Number(await sql("select coalesce(sum(l.remaining), 0) from wallet.lots l join wallet.wallets w on w.id = l.wallet_id where w.user_id = :'u'::uuid and l.status = 'open'", { u: ADMIN }));
      const before = await adminBalance();
      const receive = (token: string, qr: string, amount: number, orderId: string) =>
        wallet(token, "POST", "/wallet/admin/receive", { qr, amount, order_id: orderId, eid: EID });
      const qr = await R.key.qr({ eid: 0, wid: R.wid, kid: R.kid, ctr: ++R.ctr, amt: 300, ts: nowS() - 2 });

      // not an admin: 403 before any QR work, nothing charged
      let r = await receive(`tok-payer-1`, qr, 300, "rcv-int-1");
      assertEquals(r.status, 403, JSON.stringify(r.body));
      assertMatch(r.body, { ok: false, code: "NOT_ADMIN" });
      assertEquals(await balance(R), 1000);

      r = await receive("tok-admin", qr, 300, "rcv-int-1");
      assertEquals(r.status, 200, JSON.stringify(r.body));
      assertMatch(r.body, { ok: true, status: "APPROVED", amount: 300, replay: false });
      const receiptId = r.body.receipt_id as string;
      assertEquals(await balance(R), 700, "payer -300");
      assertEquals(await adminBalance(), before, "admin balance unchanged");
      // retry of the same request: replay, one debit
      r = await receive("tok-admin", qr, 300, "rcv-int-1");
      assertMatch(r.body, { ok: true, status: "APPROVED", replay: true, receipt_id: receiptId });
      assertEquals(await balance(R), 700);
      // a late retry (10 minutes on, QR window long past): the original approval, still one debit
      const late: Deps = { ...deps, now: () => Date.now() + 600_000 };
      r = await wallet("tok-admin", "POST", "/wallet/admin/receive", { qr, amount: 300, order_id: "rcv-int-1", eid: EID }, late);
      assertMatch(r.body, { ok: true, status: "APPROVED", replay: true, receipt_id: receiptId });
      expectDeclined(
        await wallet("tok-admin", "POST", "/wallet/admin/receive", { qr, amount: 300, order_id: "rcv-int-other", eid: EID }, late),
        "CODE_USED",
        "late, other order",
      );
      assertEquals(await balance(R), 700);
      // the same QR at a till: CODE_USED
      expectDeclined(await redeemOf(T2, qr, 300, "rcv-int-till"), "CODE_USED", "admin-charged QR at a till");
      // a till-charged QR at the admin: CODE_USED
      const tq = await R.key.qr({ eid: 0, wid: R.wid, kid: R.kid, ctr: ++R.ctr, amt: 100, ts: nowS() - 2 });
      assertMatch((await redeemOf(T2, tq, 100, "rcv-int-till-2")).body, { status: "APPROVED" });
      expectDeclined(await receive("tok-admin", tq, 100, "rcv-int-2"), "CODE_USED", "till-charged QR at the admin");
      // QR checks
      const forged = await (await TestKey.generate()).qr({ eid: 0, wid: R.wid, kid: R.kid, ctr: ++R.ctr, amt: 50, ts: nowS() - 2 });
      expectDeclined(await receive("tok-admin", forged, 50, "rcv-int-3"), "BAD_SIGNATURE");
      const mismatch = await R.key.qr({ eid: 0, wid: R.wid, kid: R.kid, ctr: ++R.ctr, amt: 50, ts: nowS() - 2 });
      expectDeclined(await receive("tok-admin", mismatch, 60, "rcv-int-4"), "AMOUNT_MISMATCH");
      const old = await R.key.qr({ eid: 0, wid: R.wid, kid: R.kid, ctr: ++R.ctr, amt: 50, ts: nowS() - 400 });
      expectDeclined(await receive("tok-admin", old, 50, "rcv-int-5"), "EXPIRED");
      const big = await R.key.qr({ eid: 0, wid: R.wid, kid: R.kid, ctr: ++R.ctr, amt: 5000, ts: nowS() - 2 });
      expectDeclined(await receive("tok-admin", big, 5000, "rcv-int-6"), "INSUFFICIENT_FUNDS");
      assertEquals(await balance(R), 600);

      // histories: the payer sees "Paid to RAVERS.IN"; the admin lists the receipt
      const w = await wallet(R.token, "GET", "/wallet");
      const row = (w.body.history as Record<string, unknown>[]).find((h) => h.id === receiptId);
      assertMatch(row ?? {}, { type: "admin_receipt", amount: 300, label: "Paid to RAVERS.IN", kid: R.kid });
      const list = await wallet("tok-admin", "GET", "/wallet/admin/receipts");
      assertEquals(list.status, 200);
      assertEquals((list.body.receipts as Record<string, unknown>[])[0].id, receiptId);
      assertEquals((await wallet(R.token, "GET", "/wallet/admin/receipts")).status, 403);
      assertEquals(await sql("select count(*) from wallet.ledger_entries where account_type = 'platform_revenue'"), "1");
    });

    await t.step("Cashfree (sandbox, mocked fetch): store order pay, confirm, webhook; top-up via webhook", async () => {
      const CF_SECRET = "itest_fake_cashfree_secret";
      const cfEnv = { GATEWAY_MODE: "cashfree_sandbox", CASHFREE_APP_ID: "itest_fake_app", CASHFREE_SECRET_KEY: CF_SECRET, SUPABASE_URL: "https://itest.example.test" };
      // A tiny Cashfree: orders by id; payments added by `pay`; one refund per refund_id, as at the real one.
      const cf = new Map<string, { amount: number; status: string; session: string; payments: Record<string, unknown>[]; refunds: Record<string, unknown>[] }>();
      let posts = 0;
      let loseNextAnswer = false;
      const cfFetch = ((input: string | URL | Request, init?: RequestInit) => {
        const url = new URL(String(input));
        const j = (status: number, body: unknown) => Promise.resolve(new Response(JSON.stringify(body), { status }));
        const rf = url.pathname.match(/^\/pg\/orders\/([^/]+)\/refunds(?:\/([^/]+))?$/);
        if (rf) {
          const paid = cf.get(rf[1]);
          if (!paid) return j(404, {});
          if (init?.method !== "POST") {
            const r = paid.refunds.find((x) => x.refund_id === rf[2]);
            return r ? j(200, r) : j(404, {});
          }
          const b = JSON.parse(String(init.body));
          if (paid.refunds.some((x) => x.refund_id === b.refund_id)) return j(409, {});
          if (paid.status !== "PAID" || b.refund_amount > paid.amount) return j(400, {});
          paid.refunds.push({ refund_id: b.refund_id, refund_amount: b.refund_amount, refund_status: "PENDING" });
          if (!loseNextAnswer) return j(200, paid.refunds[0]);
          loseNextAnswer = false;
          return Promise.reject(new TypeError("connection reset"));
        }
        const m = url.pathname.match(/^\/pg\/orders(?:\/([^/]+))?(\/payments)?$/);
        if (!m) return j(404, {});
        if (init?.method === "POST") {
          posts++;
          const b = JSON.parse(String(init.body));
          cf.set(b.order_id, { amount: b.order_amount, status: "ACTIVE", session: `sess_${posts}`, payments: [], refunds: [] });
          return j(200, { order_id: b.order_id, payment_session_id: `sess_${posts}`, order_status: "ACTIVE" });
        }
        const o = cf.get(decodeURIComponent(m[1] ?? ""));
        if (!o) return j(404, { code: "order_not_found" });
        if (m[2]) return j(200, o.payments);
        return j(200, { order_id: m[1], order_amount: o.amount, order_currency: "INR", order_status: o.status, payment_session_id: o.session });
      }) as typeof fetch;
      const cfDeps: Deps = { db, auth, env: cfEnv, now: () => Date.now(), fetch: cfFetch };
      const pay = (id: string, cfPayId: number) => {
        const o = cf.get(id)!;
        o.status = "PAID";
        o.payments.push({ cf_payment_id: cfPayId, payment_status: "SUCCESS", payment_group: "upi" });
      };
      const signedHook = async (body: unknown) => {
        const raw = rawBody(body);
        const ts = String(Date.now());
        const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(CF_SECRET), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
        const sig = btoa(String.fromCharCode(...new Uint8Array(await crypto.subtle.sign("HMAC", key, new Uint8Array([...new TextEncoder().encode(ts), ...raw])))));
        return res(await webhookHandle(new Request("http://edge.local/functions/v1/gateway-webhook", {
          method: "POST", body: new Uint8Array(raw), headers: { "x-webhook-timestamp": ts, "x-webhook-signature": sig },
        }), cfDeps));
      };
      const success = (orderId: string, amount: number, cfPayId: number) => ({
        type: "PAYMENT_SUCCESS_WEBHOOK",
        data: {
          order: { order_id: orderId, order_amount: amount, order_currency: "INR" },
          payment: { cf_payment_id: cfPayId, payment_status: "SUCCESS", payment_amount: amount, payment_group: "upi" },
        },
      });

      const P = await newPayer(15);
      await sql("insert into wallet.catalog_prices (kind, ref, price) values ('product', 'itest-tee', 999)");
      await sql("insert into public.profiles (id, email, phone) values (:'u'::uuid, 'p12@edge.test', '')", { u: P.id });
      const mkOrder = (total: number) =>
        sql(`insert into public.orders (user_id, items, shipping_address, total, payment_method, checkout_source)
             values (:'u'::uuid, '[{"id":"l1","product":{"id":"itest-tee"},"quantity":2}]'::jsonb, '{"city":"Pune"}'::jsonb,
                     :'t'::int, 'upi', 'direct') returning id`, { u: P.id, t: String(total) });
      const ord = await mkOrder(1998);
      const cheat = await mkOrder(10);
      const payOrder = (id: string, body: unknown = {}, token = P.token) => wallet(token, "POST", `/checkout/orders/${id}/pay`, body, cfDeps);

      // someone else's order: 404; a client total below the catalog: PRICE_MISMATCH; no phone: PHONE_REQUIRED
      assertEquals((await payOrder(ord, {}, "tok-payer-1")).status, 404);
      assertMatch((await payOrder(cheat, { phone: "9876543210" })).body, { ok: false, code: "PRICE_MISMATCH" });
      assertEquals(await sql("select phone from public.profiles where id = :'u'::uuid", { u: P.id }), "9876543210", "phone saved");
      await sql("update public.profiles set phone = '' where id = :'u'::uuid", { u: P.id });
      assertMatch((await payOrder(ord)).body, { ok: false, code: "PHONE_REQUIRED" });
      assertEquals(posts, 0, "no Cashfree order for a refused checkout");

      // pay: one Cashfree order for the catalog amount; a retry reuses it (same id, no second POST)
      const first = await payOrder(ord, { phone: "+91 98765 43210" });
      assertEquals(first.status, 200, JSON.stringify(first.body));
      const gid = first.body.gateway_order_id as string;
      assertMatch(first.body, { amount: 1998, gateway: "cashfree" });
      assertMatch(first.body.checkout as Record<string, unknown>, { type: "cashfree", order_id: gid, payment_session_id: "sess_1", environment: "SANDBOX" });
      const again = await payOrder(ord);
      assertEquals(again.body.gateway_order_id, gid, "reused");
      assertEquals(posts, 1);
      assertEquals(await sql("select count(*) from wallet.gateway_orders where ref_id = :'r'::uuid", { r: ord }), "1");
      const expires = Date.parse(await sql("select to_json(expires_at)#>>'{}' from wallet.gateway_orders where gateway_order_id = :'g'", { g: gid }));
      assert(Math.abs(expires - (Date.now() + ORDER_EXPIRY_MS)) < 60_000, "30-minute expiry");

      // confirm before paying: pending; after: paid once, then a replay
      const confirm = () => wallet(P.token, "POST", `/checkout/${gid}/confirm`, undefined, cfDeps);
      assertEquals((await confirm()).body, { status: "pending", ok: true });
      pay(gid, 900001);
      assertEquals((await confirm()).body, { status: "paid", outcome: "paid", replay: false, ok: true });
      assertEquals((await confirm()).body, { status: "paid", outcome: "paid", replay: true, ok: true });
      assertEquals(await sql("select payment_status || '/' || payment_method from public.orders where id = :'r'::uuid", { r: ord }), "paid/upi");
      assertEquals(await sql("select count(*) from wallet.ledger_txns where kind = 'gateway_payment'"), "1");
      // the late webhook for the same payment: 200, no second credit
      const late = await signedHook(success(gid, 1998, 900001));
      assertEquals(late.body, { status: "paid", replay: true, ok: true });
      assertEquals(await sql("select count(*) from wallet.ledger_txns where kind = 'gateway_payment'"), "1");
      assertEquals((await wallet("tok-payer-1", "POST", `/checkout/${gid}/confirm`, undefined, cfDeps)).status, 404, "not your order");

      // a top-up paid at Cashfree, credited by the signed webhook (twice: once)
      const tu = await wallet(P.token, "POST", "/wallet/topups", { amount: 700 }, cfDeps);
      assertEquals(tu.status, 200, JSON.stringify(tu.body));
      const tgid = tu.body.gateway_order_id as string;
      assertEquals(await sql("select gateway_order_id from wallet.topups where id = :'t'::uuid", { t: tu.body.topup_id as string }), tgid);
      assertEquals((await signedHook(success(tgid, 700, 900002))).body, { status: "paid", replay: false, ok: true });
      assertEquals((await signedHook(success(tgid, 700, 900002))).body, { status: "paid", replay: true, ok: true });
      assertEquals(await balance(P), 700);
      const st = await wallet(P.token, "POST", `/checkout/${tgid}/confirm`, undefined, cfDeps);
      assertMatch(st.body, { status: "paid", replay: true });

      // Cashfree down while creating: the gateway order is marked failed and the next try gets a new one
      const down: Deps = { ...cfDeps, fetch: (() => Promise.resolve(new Response("{}", { status: 500 }))) as typeof fetch };
      const ord3 = await mkOrder(999 * 2);
      assertEquals((await wallet(P.token, "POST", `/checkout/orders/${ord3}/pay`, {}, down)).status, 502);
      assertEquals(await sql("select status from wallet.gateway_orders where ref_id = :'r'::uuid", { r: ord3 }), "failed");
      const retry = await payOrder(ord3);
      assertEquals(retry.status, 200);
      assertEquals(await sql("select string_agg(status, ',' order by created_at) from wallet.gateway_orders where ref_id = :'r'::uuid", { r: ord3 }), "failed,created");

      // a correctly signed payment in another currency: alerted once, refused with 200, never credited
      const usd = success(tgid, 700, 900003);
      usd.data.order.order_currency = "USD";
      assertEquals((await signedHook(usd)).body, { status: "refused", code: "AMOUNT_MISMATCH", ok: true });
      assertEquals((await signedHook(usd)).status, 200);
      assertEquals(await sql("select count(*) || '/' || max(detail->>'currency') from wallet.alerts where kind = 'gateway_amount_mismatch' and detail->>'payment_id' = '900003'"), "1/USD");
      assertEquals(await balance(P), 700);

      // a payment nobody told us about (no confirm, no webhook): the server's own check credits it, once
      const CHECK_KEY = "itest-fake-check-key";
      await sql("insert into vault.decrypted_secrets (name, decrypted_secret) values ('gateway_check_key', :'k')", { k: CHECK_KEY });
      const check = async (key: string) =>
        res(await webhookHandle(new Request("http://edge.local/functions/v1/gateway-webhook/check", { method: "POST", headers: { "x-check-key": key } }), cfDeps));
      const missed = await mkOrder(1998);
      const mgid = (await payOrder(missed)).body.gateway_order_id as string;
      const status = () => sql("select o.payment_status || '/' || g.status from public.orders o join wallet.gateway_orders g on g.ref_id = o.id where o.id = :'r'::uuid", { r: missed });
      pay(mgid, 900004);
      assertEquals((await check(CHECK_KEY)).body, { checked: 0, paid: 0, refunded: 0, errors: 0, ok: true }, "not due in its first minute");
      await sql("update wallet.gateway_orders set next_check_at = now(), status = 'expired' where gateway_order_id = :'g'", { g: mgid });
      assertEquals((await check("wrong")).status, 401);
      assertEquals(await status(), "pending/expired", "a wrong key does nothing");
      assertEquals((await check(CHECK_KEY)).body, { checked: 1, paid: 1, refunded: 0, errors: 0, ok: true });
      assertEquals(await status(), "paid/paid");
      await sql("update wallet.gateway_orders set next_check_at = now() where gateway_order_id = :'g'", { g: mgid });
      assertEquals((await check(CHECK_KEY)).body, { checked: 0, paid: 0, refunded: 0, errors: 0, ok: true }, "a paid order is not asked about again");
      assertEquals(await sql("select count(*) from wallet.ledger_txns x join wallet.gateway_orders g on g.id = x.ref_id where g.gateway_order_id = :'g'", { g: mgid }), "1", "credited once");

      // paid twice: the buyer leaves the first payment open, pays with a second one, then the first goes through too
      const twice = await mkOrder(1998);
      const g1 = (await payOrder(twice)).body.gateway_order_id as string;
      await sql("update wallet.gateway_orders set expires_at = now() + interval '4 minutes' where gateway_order_id = :'g'", { g: g1 });
      const g2 = (await payOrder(twice)).body.gateway_order_id as string;
      assert(g2 !== g1, "a new payment");
      pay(g2, 900005);
      assertEquals((await wallet(P.token, "POST", `/checkout/${g2}/confirm`, undefined, cfDeps)).body, { status: "paid", outcome: "paid", replay: false, ok: true });
      pay(g1, 900006);
      assertEquals((await signedHook(success(g1, 1998, 900006))).body, { status: "needs_refund", replay: false, ok: true });
      const revenue = () =>
        sql(`select sum(e.amount) from wallet.ledger_entries e join wallet.ledger_txns x on x.id = e.txn_id
               join wallet.gateway_orders g on g.id = x.ref_id where g.ref_id = :'r'::uuid and e.account_type = 'store_revenue'`, { r: twice });
      const refundStatus = () => sql("select coalesce(refund_status, '(none)') from wallet.gateway_orders where gateway_order_id = :'g'", { g: g1 });
      const later = () => sql("update wallet.gateway_orders set refund_check_at = now() where refund_check_at is not null");
      assertEquals(await revenue(), "3996");

      loseNextAnswer = true; // Cashfree makes the refund, but its answer never reaches us
      assertEquals((await check(CHECK_KEY)).body, { checked: 0, paid: 0, refunded: 0, errors: 1, ok: true });
      assertEquals(await refundStatus(), "(none)", "we do not know");
      assertEquals((await check(CHECK_KEY)).body, { checked: 0, paid: 0, refunded: 0, errors: 0, ok: true }, "held until the next run");
      await later();
      assertEquals((await check(CHECK_KEY)).body, { checked: 0, paid: 0, refunded: 0, errors: 0, ok: true });
      assertEquals(await refundStatus(), "pending", "asked again: Cashfree still has the one refund");
      cf.get(g1)!.refunds[0].refund_status = "SUCCESS";
      await later();
      assertEquals((await check(CHECK_KEY)).body, { checked: 0, paid: 0, refunded: 1, errors: 0, ok: true });
      await later();
      assertEquals((await check(CHECK_KEY)).body, { checked: 0, paid: 0, refunded: 0, errors: 0, ok: true }, "finished");
      assertEquals(await refundStatus(), "done");
      assertEquals(cf.get(g1)!.refunds.map((x) => x.refund_amount), [1998], "the whole payment went back, once");
      assertEquals(cf.get(g2)!.refunds, [], "the payment for the order stays");
      assertEquals(await revenue(), "1998", "the books hold one payment");
      assertEquals(await sql("select payment_status || '/' || status from public.orders where id = :'r'::uuid", { r: twice }), "paid/Placed");

      // GET /wallet/config
      assertEquals((await wallet(P.token, "GET", "/wallet/config", undefined, cfDeps)).body, { gateway_mode: "cashfree_sandbox", token_loads_enabled: true, ok: true });
    });

    await t.step("ledger invariants: no drift, balanced txns, no negative purse; no QR in logs", async () => {
      assertEquals(await sql("select count(*) from wallet_private.balance_drift"), "0");
      assertEquals(
        await sql(`select count(*) from (select t.id from wallet.ledger_txns t left join wallet.ledger_entries e on e.txn_id = t.id
                    group by t.id having count(e.id) < 2 or coalesce(sum(e.amount), 0) <> 0) x`),
        "0",
      );
      assertEquals(await sql("select count(*) from wallet.lots where remaining < 0"), "0");
      assert(logLines.length > 50, "handlers logged");
      for (const l of logLines) assert(!l.includes("RVR1:"), `QR in log: ${l}`);
    });
  },
});
