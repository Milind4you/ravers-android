// `wallet` Edge Function (CONTRACT section 3). User JWT required; wallet flag gated.
//
//   POST /wallet/keys                   {public_key, platform, ts, pop_sig}
//   GET  /wallet
//   GET  /wallet/events
//   GET  /wallet/config                 {gateway_mode, token_loads_enabled}        (no wallet flag needed)
//   POST /wallet/topups                 {amount, phone?} -> {topup_id, gateway, gateway_order_id, amount, checkout}
//   POST /wallet/topups/{id}/complete   dummy gateway only
//   POST /checkout/orders/{id}/pay      {phone?} -> {gateway_order_id, gateway, amount, checkout}  (no wallet flag)
//   POST /checkout/tickets/{id}/pay     {phone?} -> {gateway_order_id, gateway, amount, checkout}  (no wallet flag)
//     (either pay route answers {status: "pending", gateway_order_id, ...} without checkout when the order
//     is already paid at the gateway but not credited yet: the app confirms it instead)
//   POST /checkout/{gateway_order_id}/confirm -> {status: paid | pending | failed, outcome?, balance?, code?}
//   POST /wallet/admin/receive          {qr, amount, order_id, eid}  admin or party admin -> 200 APPROVED / DECLINED
//   GET  /wallet/admin/receipts         admin or party admin: own receipts, newest 50
//
// Payments (docs/superpowers/specs/2026-11-21-cashfree-payments-design.md): every gateway order is opened in
// SQL first (open_gateway_order: owner, pending, catalog price, party gate; an open row is reused), then
// created at the gateway with the server's amount. A gateway creation failure marks our row failed (502), so
// the next try makes a new one. A reused row gets its checkout data from the gateway again (resumeOrder).
// Money is only credited from a gateway-side status (confirm) or a signed webhook, via credit_gateway_order.
// The checkout routes are not behind the wallet flag: store orders and party passes are for everyone.
//
// Admin routes answer 403 NOT_ADMIN unless flags_for(user).is_admin or .party_admin; SQL re-checks. Logs carry only
// receipt_id / kid / ctr / code, never the QR string.

import { b64decode, requirePop, requirePublicKey, requireUser, requireWalletEnabled } from "../_shared/auth.ts";
import { byteaArg, PG_INT4_MAX } from "../_shared/db.ts";
import { APPROVED_MESSAGE, type Code, HttpError, isCode, messageFor, REPLAY_MESSAGE } from "../_shared/errors.ts";
import { GatewayOrderNotFoundError, ORDER_EXPIRY_MS } from "../_shared/cashfree.ts";
import {
  type GatewayAdapter,
  type GatewayCustomer,
  gatewayFromEnv,
  gatewayModeFromEnv,
  type GatewayOrder,
  type ResumedOrder,
} from "../_shared/gateway.ts";
import { creditGatewayPayment } from "../_shared/gateway_credit.ts";
import {
  type AuthUser,
  type Deps,
  expectOk,
  guard,
  isIntInRange,
  json,
  log,
  matchRoute,
  ok,
  omit,
  parseJsonObject,
  readBody,
  requireInt,
  requireUuid,
  route,
  type Route,
  routePath,
} from "../_shared/http.ts";
import { decodeQr, QrFormatError, verifyQrSignature } from "../_shared/qr.ts";
import { qrWindow } from "../_shared/qr_window.ts";

export const FUNCTION_NAME = "wallet";

interface Ctx {
  req: Request;
  deps: Deps;
  user: AuthUser;
  body: Uint8Array;
  /** flags_for(user).is_admin; the SQL admin functions check again. */
  isAdmin: boolean;
  /** flags_for(user).party_admin: may receive for the party it is an admin of; SQL checks again. */
  partyAdmin: boolean;
}

const ORDER_ID_RE = /^[A-Za-z0-9_-]{1,64}$/;

function requireGateway(deps: Deps): GatewayAdapter {
  const gw = gatewayFromEnv(deps.env, { fetch: deps.fetch, now: () => deps.now() });
  if (!gw) throw new HttpError("INTERNAL", "Payments are not available right now", 503);
  return gw;
}

// ---------------------------------------------------------------------------------------------
// Payments

const GATEWAY_ORDER_ID_RE = /^[A-Za-z0-9_.:-]{1,128}$/;
const EMAIL_RE = /^[^\s@]{1,64}@[^\s@]{1,190}\.[^\s@]{2,63}$/;

/** A gateway call failed or answered badly: 502, logged without any request data. */
function gatewayDown(route: string, e: unknown): HttpError {
  log("error", "gateway_call_failed", { route, error: e instanceof Error ? e.name : "non-error thrown" });
  return new HttpError("INTERNAL", "The payment gateway is not responding. Try again.", 502);
}

/** 10 digits after stripping spaces, dashes, brackets and an optional +91 or 0 prefix; else null. */
export function normalisePhone(raw: string): string | null {
  let d = raw.replace(/[\s()-]/g, "");
  if (d.startsWith("+91")) d = d.slice(3);
  else if (d.length === 11 && d.startsWith("0")) d = d.slice(1);
  return /^[0-9]{10}$/.test(d) ? d : null;
}

/** Whether token loads are allowed: always outside cashfree_production; there, app_config token_loads_enabled. */
async function tokenLoadsEnabled(deps: Deps): Promise<boolean> {
  const mode = gatewayModeFromEnv(deps.env);
  if (mode === null) return false;
  if (mode !== "cashfree_production") return true;
  const cfg = expectOk("payment_config", await deps.db.rpc("payment_config", {}));
  return cfg.token_loads_enabled === true;
}

/**
 * The gateway customer. A `phone` in the body is normalised (400 when it isn't a phone number) and saved
 * to the profile; else the profile's phone; else 409 PHONE_REQUIRED. The dummy gateway needs no phone.
 */
async function checkoutCustomer(deps: Deps, user: AuthUser, gw: GatewayAdapter, b: Record<string, unknown>): Promise<GatewayCustomer> {
  let given: string | null = null;
  if (b.phone !== undefined && b.phone !== null) {
    if (typeof b.phone !== "string" || b.phone.length > 32) throw new HttpError("BAD_REQUEST", "Invalid phone number");
    given = normalisePhone(b.phone);
    if (given === null) throw new HttpError("BAD_REQUEST", "Invalid phone number");
  }
  if (gw.name === "dummy") return { id: user.id, phone: given ?? "" };
  const c = expectOk("checkout_customer", await deps.db.rpc("checkout_customer", { p_user: user.id, p_phone: given }));
  const phone = typeof c.phone === "string" ? normalisePhone(c.phone) : null;
  if (phone === null) throw new HttpError("PHONE_REQUIRED");
  const customer: GatewayCustomer = { id: user.id, phone };
  if (typeof c.email === "string" && EMAIL_RE.test(c.email)) customer.email = c.email;
  return customer;
}

async function failGatewayOrder(deps: Deps, gatewayOrderId: string): Promise<void> {
  try {
    await deps.db.rpc("fail_gateway_order", { p_gateway_order_id: gatewayOrderId });
  } catch (e) {
    // The row then simply expires (expire_gateway_orders); never hide the original failure.
    log("error", "fail_gateway_order_failed", { gateway_order_id: gatewayOrderId, error: e instanceof Error ? e.name : "?" });
  }
}

/** Checkout data for the app, or (paid at the gateway, not credited yet) just the id to confirm later. */
type OpenedCheckout = { gatewayOrderId: string; order: GatewayOrder } | { gatewayOrderId: string; pending: true };

/** The pay routes' answer: the checkout, or {status: "pending"} for an order to confirm instead of paying. */
function checkoutResponse(gw: GatewayAdapter, amount: number, c: OpenedCheckout, extra: Record<string, unknown> = {}): Response {
  if ("pending" in c) return ok({ status: "pending", ...extra, gateway_order_id: c.gatewayOrderId, gateway: gw.name, amount });
  return ok({ ...extra, gateway_order_id: c.gatewayOrderId, gateway: gw.name, amount, checkout: c.order.checkout });
}

/**
 * Opens (or reuses) the gateway order for a ref and returns its checkout data. `firstRef` is the gateway
 * reference to use for a new order (a top-up's, fixed by create_topup); otherwise a fresh uuid. A failed
 * create is looked up first (lost reply, or a double tap's 409): an order that exists is resumed, the row
 * is only marked failed when there is none (502). A reused order the gateway reports expired / for another
 * amount is marked failed and replaced once. One the gateway reports paid is confirmed: credited -> 409
 * ORDER_ALREADY_PAID; not credited (no payment id yet, refused) -> pending.
 */
async function openCheckout(
  deps: Deps,
  user: AuthUser,
  gw: GatewayAdapter,
  kind: "topup" | "order" | "ticket",
  refId: string,
  amount: number,
  customer: GatewayCustomer,
  firstRef?: string,
): Promise<OpenedCheckout> {
  const route = `pay ${kind}`;
  for (let attempt = 0; attempt < 2; attempt++) {
    const gwRef = attempt === 0 && firstRef ? firstRef : crypto.randomUUID();
    const opened = expectOk(
      "open_gateway_order",
      await deps.db.rpc("open_gateway_order", {
        p_user: user.id,
        p_kind: kind,
        p_ref: refId,
        p_amount: amount,
        p_gateway: gw.name,
        p_gateway_order_id: gw.orderIdFor(gwRef),
        p_expires_at: new Date(deps.now() + ORDER_EXPIRY_MS).toISOString(),
      }),
    );
    const gatewayOrderId = String(opened.gateway_order_id);
    let resumed: ResumedOrder;
    if (opened.reused !== true) {
      try {
        const order = await gw.createOrder(gwRef, amount, customer);
        log("info", "gateway_order_created", { kind, gateway_order_id: gatewayOrderId, amount });
        return { gatewayOrderId, order };
      } catch (e) {
        // The order may exist anyway: the reply was lost after Cashfree made it, or a double tap created it
        // first ("order already exists", 409). Look it up before giving up on the row.
        let found: ResumedOrder | null = null;
        try {
          found = await gw.resumeOrder(gatewayOrderId, amount, customer, { createIfMissing: false });
        } catch {
          found = null;
        }
        if (found === null || found.state === "missing" || found.state === "closed") {
          await failGatewayOrder(deps, gatewayOrderId);
          throw gatewayDown(route, e);
        }
        resumed = found;
      }
    } else {
      try {
        resumed = await gw.resumeOrder(gatewayOrderId, amount, customer);
      } catch (e) {
        throw gatewayDown(route, e);
      }
    }
    if (resumed.state === "open") {
      log("info", "gateway_order_reused", { kind, gateway_order_id: gatewayOrderId });
      return { gatewayOrderId, order: resumed.order };
    }
    if (resumed.state === "paid") {
      // Paid at the gateway: credit it now. Only a credit that went through is "already paid"; otherwise the
      // app confirms later (pending recovery) with this gateway_order_id.
      const st = expectOk("gateway_order_status", await deps.db.rpc("gateway_order_status", { p_gateway_order_id: gatewayOrderId }));
      const c = await confirmGatewayOrder(deps, gw, st);
      if (c.status === "paid") throw new HttpError("ORDER_ALREADY_PAID");
      log("warn", "gateway_order_paid_not_credited", { kind, gateway_order_id: gatewayOrderId, status: String(c.status) });
      return { gatewayOrderId, pending: true };
    }
    await failGatewayOrder(deps, gatewayOrderId); // closed at the gateway: make a new one
  }
  throw gatewayDown(route, new Error("gateway order could not be replaced"));
}

/**
 * The final word on a gateway order (gateway_order_status row): paid in our DB -> paid; else the gateway's
 * own status. PAID with a payment id is credited through credit_gateway_order (once; a replay is paid too).
 * PAID without a payment id, ACTIVE, or unknown at the gateway is pending; EXPIRED / TERMINATED is failed
 * (the row is marked failed so the ref can be paid again).
 */
async function confirmGatewayOrder(deps: Deps, gw: GatewayAdapter, row: Record<string, unknown>): Promise<Record<string, unknown>> {
  const gatewayOrderId = String(row.gateway_order_id);
  if (row.status === "paid") return { status: "paid", outcome: row.outcome, replay: true };
  const open = row.status === "created";
  // The dummy gateway has no order status (top-ups complete via /complete or the dummy webhook).
  if (gw.name === "dummy" || row.gateway !== gw.name) return { status: open ? "pending" : "failed" };
  let s;
  try {
    s = await gw.fetchOrder(gatewayOrderId);
  } catch (e) {
    if (e instanceof GatewayOrderNotFoundError) return { status: open ? "pending" : "failed" };
    throw gatewayDown("confirm", e);
  }
  if (s.status === "PAID") {
    if (!s.paymentId) return { status: "pending" };
    const r = await creditGatewayPayment(deps.db, { orderId: gatewayOrderId, paymentId: s.paymentId, amount: s.amount, method: s.method });
    if (!r.ok) return { status: "failed", code: r.code };
    return { status: "paid", outcome: r.status, replay: r.replay, balance: r.balance };
  }
  if (s.status === "ACTIVE") return { status: "pending" };
  if (open) await failGatewayOrder(deps, gatewayOrderId);
  return { status: "failed" };
}

/** POST /checkout/{orders|tickets}/{id}/pay */
async function payRef(ctx: Ctx, kind: "order" | "ticket", idParam: string): Promise<Response> {
  const { deps, user } = ctx;
  const gw = requireGateway(deps);
  const refId = requireUuid(idParam, `${kind} id`);
  const b = parseJsonObject(ctx.body, true);
  const total = expectOk("gateway_ref_total", await deps.db.rpc("gateway_ref_total", { p_user: user.id, p_kind: kind, p_ref: refId }));
  if (!isIntInRange(total.amount, 1, Number.MAX_SAFE_INTEGER)) throw new HttpError("BAD_REQUEST", "Nothing to pay");
  const amount = total.amount;
  const customer = await checkoutCustomer(deps, user, gw, b);
  return checkoutResponse(gw, amount, await openCheckout(deps, user, gw, kind, refId, amount, customer));
}

function requireAdmin(ctx: Ctx): void {
  if (!ctx.isAdmin && !ctx.partyAdmin) throw new HttpError("NOT_ADMIN");
}

function declined(code: Code): Response {
  return json(200, { ok: true, status: "DECLINED", code, message: messageFor(code) });
}

/**
 * Admin Receive Tokens: an admin charges a payer's normal Pay QR (v1, eid 0) for RAVERS.IN. Mirrors the
 * till's redeem checks; business outcomes are 200.
 *
 *   0. caller is an admin or party admin                       -> 403 NOT_ADMIN
 *   1. body: qr, amount (integer >= 1), order_id, eid (the party, integer >= 1) -> 400
 *   2. decode                                   -> BAD_QR
 *   3. key_for_verify(kid), missing             -> WALLET_FROZEN
 *   4. signature                                -> BAD_SIGNATURE
 *   5. eid != 0                                 -> WRONG_EVENT
 *   6. key/wallet not active or wid mismatch    -> WALLET_FROZEN; outside the QR window -> EXPIRED.
 *      First admin_find_replay(admin, kid, ctr, order, amt): a committed receipt of this exact signed QR
 *      for this admin and order keeps its original approval (AMOUNT_MISMATCH if amt != amount, as inside
 *      the window); a code charged otherwise is CODE_USED. So a late retry is never told "expired".
 *   7. amt != amount                            -> AMOUNT_MISMATCH
 *   8. wallet_svc_admin_receive with p_party = body eid (NOT_ADMIN from SQL -> 403; PARTY_CLOSED -> declined)
 *
 * The payer's balance is not returned to the admin.
 */
function receiveApproved(res: Record<string, unknown>, ids: { kid: number; ctr: number }): Response {
  const replay = res.replay === true;
  log("info", replay ? "admin_receive_replayed" : "admin_receive_approved", { receipt_id: String(res.receipt_id), ...ids });
  return ok({
    status: "APPROVED",
    receipt_id: res.receipt_id,
    amount: res.amount,
    replay,
    message: replay ? REPLAY_MESSAGE : APPROVED_MESSAGE,
  });
}

async function adminReceive(ctx: Ctx): Promise<Response> {
  const { deps, user } = ctx;
  requireAdmin(ctx);
  const b = parseJsonObject(ctx.body);
  if (typeof b.qr !== "string") throw new HttpError("BAD_REQUEST", "qr required");
  const amount = requireInt(b.amount, "amount", 1, Number.MAX_SAFE_INTEGER);
  if (typeof b.order_id !== "string" || !ORDER_ID_RE.test(b.order_id)) {
    throw new HttpError("BAD_REQUEST", "order_id must be 1-64 characters [A-Za-z0-9_-]");
  }
  const orderId = b.order_id;
  const party = requireInt(b.eid, "eid", 1, PG_INT4_MAX);
  const decline = (code: Code, ids: { kid?: number; ctr?: number } = {}) => {
    log("info", "admin_receive_declined", { ...ids, code });
    return declined(code);
  };

  let q;
  try {
    q = decodeQr(b.qr);
  } catch (e) {
    if (e instanceof QrFormatError) return decline("BAD_QR");
    throw e;
  }
  const ids = { kid: q.kid, ctr: q.ctr };

  const key = await deps.db.rpc("key_for_verify", { p_kid: q.kid });
  if (key === null || typeof key !== "object" || (key as { ok?: unknown }).ok !== true) {
    if ((key as { code?: unknown } | null)?.code !== "WALLET_FROZEN") log("error", "key_for_verify_unexpected", ids);
    return decline("WALLET_FROZEN", ids);
  }
  const k = key as Record<string, unknown>;
  const pub = b64decode(k.public_key_b64);
  if (!pub || !(await verifyQrSignature(pub, q.signed, q.sig))) return decline("BAD_SIGNATURE", ids);

  if (q.eid !== 0) return decline("WRONG_EVENT", ids);

  const frozen = k.status !== "active" || (k.wallet_status !== undefined && k.wallet_status !== "active") ||
    typeof k.wallet_id !== "string" || k.wallet_id.toLowerCase() !== q.wid;
  const { maxAge, maxFuture } = qrWindow(deps.env, k);
  const nowS = Math.floor(deps.now() / 1000);
  const expired = nowS - q.ts > maxAge || q.ts - nowS > maxFuture;
  if (frozen || expired) {
    const found = await deps.db.rpc("admin_find_replay", {
      p_admin: user.id,
      p_kid: q.kid,
      p_ctr: q.ctr,
      p_order_id: orderId,
      p_amount: q.amt,
    });
    const f = (found !== null && typeof found === "object" ? found : {}) as Record<string, unknown>;
    if (f.ok !== true) log("error", "admin_find_replay_unexpected", ids);
    else if (f.found === true) {
      if (q.amt !== amount) return decline("AMOUNT_MISMATCH", ids);
      if (f.status === "APPROVED" && f.amount === q.amt) return receiveApproved(f, ids);
      return decline("CODE_USED", ids);
    }
    return decline(frozen ? "WALLET_FROZEN" : "EXPIRED", ids);
  }

  if (q.amt !== amount) return decline("AMOUNT_MISMATCH", ids);

  const r = await deps.db.rpc("admin_receive", {
    p_admin: user.id,
    p_kid: q.kid,
    p_ctr: q.ctr,
    p_wid: q.wid,
    p_eid: q.eid,
    p_amount: amount,
    p_order_id: orderId,
    p_signed_ts: q.ts,
    p_party: party,
  });
  const res = (r !== null && typeof r === "object" ? r : {}) as Record<string, unknown>;
  if (res.ok === true && res.status === "APPROVED") return receiveApproved(res, ids);
  if (res.ok === false && isCode(res.code)) {
    if (res.code === "NOT_ADMIN" || res.code === "BAD_REQUEST") throw new HttpError(res.code);
    return decline(res.code, ids);
  }
  log("error", "admin_receive_unexpected_result", ids);
  throw new HttpError("INTERNAL");
}

const routes: Route<Ctx>[] = [
  route("POST", "/wallet/keys", async ({ deps, user, body }) => {
    const b = parseJsonObject(body);
    const pub = requirePublicKey(b.public_key);
    if (b.platform !== "android" && b.platform !== "ios") throw new HttpError("BAD_REQUEST", "Invalid platform");
    await requirePop(pub, `RVRKEY1|${user.id}|${b.ts}`, b.ts, b.pop_sig, deps.now());
    const r = expectOk(
      "register_key",
      await deps.db.rpc("register_key", { p_user: user.id, p_public_key: byteaArg(pub), p_platform: b.platform }),
    );
    log("info", "key_registered", { kid: r.kid as number });
    return ok({ kid: r.kid, wallet_id: r.wallet_id, server_time_ms: deps.now() });
  }),

  route("GET", "/wallet", async ({ deps, user }) => {
    const r = expectOk("get_wallet", await deps.db.rpc("get_wallet", { p_user: user.id }));
    return ok(omit(r, "ok"));
  }),

  route("GET", "/wallet/events", async ({ deps }) => {
    const r = expectOk("open_events", await deps.db.rpc("open_events", {}));
    return ok(omit(r, "ok"));
  }),

  route("POST", "/wallet/topups", async ({ deps, user, body }) => {
    const gw = requireGateway(deps);
    const b = parseJsonObject(body);
    // Tokens are universal: a legacy `eid` in the body is ignored and never sent to SQL.
    const amount = requireInt(b.amount, "amount", 1, Number.MAX_SAFE_INTEGER);
    if (!(await tokenLoadsEnabled(deps))) throw new HttpError("TOKEN_LOADS_OFF");
    const customer = await checkoutCustomer(deps, user, gw, b);
    const ref = crypto.randomUUID();
    const r = expectOk(
      "create_topup",
      await deps.db.rpc("create_topup", {
        p_user: user.id,
        p_amount: amount,
        p_gateway: gw.name,
        p_gateway_order_id: gw.orderIdFor(ref),
      }),
    );
    const topupId = requireUuid(r.topup_id, "topup id");
    const opened = await openCheckout(deps, user, gw, "topup", topupId, amount, customer, ref);
    log("info", "topup_created", { topup_id: topupId, amount });
    return checkoutResponse(gw, amount, opened, { topup_id: r.topup_id });
  }),

  route("POST", "/wallet/topups/:id/complete", async ({ deps, user, body }, params) => {
    const gw = requireGateway(deps);
    if (gw.name !== "dummy") throw new HttpError("NOT_FOUND");
    parseJsonObject(body, true);
    const topupId = requireUuid(params.id, "topup id");
    const owner = expectOk("topup_owner", await deps.db.rpc("topup_owner", { p_topup: topupId }));
    // Someone else's top-up reads as missing, so ids can't be probed.
    if (typeof owner.user_id !== "string" || owner.user_id.toLowerCase() !== user.id) throw new HttpError("NOT_FOUND");
    const paymentId = `dummy_pay_${topupId}`;
    const g = await deps.db.rpc("credit_gateway_order", {
      p_gateway_order_id: owner.gateway_order_id as string,
      p_payment_id: paymentId,
      p_amount: owner.amount as number,
      p_method: null,
    });
    let status: unknown;
    let balance: unknown;
    if ((g as { code?: unknown } | null)?.code === "NOT_FOUND") {
      // A top-up made before gateway orders existed: credit it directly, as before.
      const r = expectOk(
        "credit_topup",
        await deps.db.rpc("credit_topup", {
          p_gateway_order_id: owner.gateway_order_id as string,
          p_gateway_payment_id: paymentId,
          p_amount: owner.amount as number,
        }),
      );
      status = r.status;
      balance = r.balance;
    } else {
      const r = expectOk("credit_gateway_order", g);
      status = r.replay === true ? "already_credited" : "credited";
      balance = r.balance;
    }
    log("info", "topup_completed", { topup_id: topupId, status: String(status) });
    return ok({ status, balance });
  }),

  route("POST", "/wallet/admin/receive", (ctx) => adminReceive(ctx)),

  route("GET", "/wallet/admin/receipts", async (ctx) => {
    requireAdmin(ctx);
    const r = expectOk("admin_receipts", await ctx.deps.db.rpc("admin_receipts", { p_admin: ctx.user.id }));
    return ok(omit(r, "ok"));
  }),
];

/** Signed-in user only, no wallet flag: payments for store orders and party passes are for everyone. */
const ungatedRoutes: Route<Ctx>[] = [
  route("GET", "/wallet/config", async ({ deps }) => {
    return ok({ gateway_mode: gatewayModeFromEnv(deps.env), token_loads_enabled: await tokenLoadsEnabled(deps) });
  }),
  route("POST", "/checkout/orders/:id/pay", (ctx, params) => payRef(ctx, "order", params.id)),
  route("POST", "/checkout/tickets/:id/pay", (ctx, params) => payRef(ctx, "ticket", params.id)),
  route("POST", "/checkout/:gid/confirm", async ({ deps, user, body }, params) => {
    const gw = requireGateway(deps);
    parseJsonObject(body, true);
    if (!GATEWAY_ORDER_ID_RE.test(params.gid)) throw new HttpError("BAD_REQUEST", "Invalid gateway order id");
    const row = expectOk("gateway_order_status", await deps.db.rpc("gateway_order_status", { p_gateway_order_id: params.gid }));
    // Someone else's gateway order reads as missing.
    if (typeof row.user_id !== "string" || row.user_id.toLowerCase() !== user.id) throw new HttpError("NOT_FOUND");
    const r = await confirmGatewayOrder(deps, gw, row);
    log("info", "gateway_order_confirmed", { gateway_order_id: params.gid, status: String(r.status) });
    return ok(r);
  }),
];
const UNGATED = new Set(ungatedRoutes);

export function handle(req: Request, deps: Deps): Promise<Response> {
  const path = routePath(req.url, FUNCTION_NAME);
  return guard(`${FUNCTION_NAME} ${req.method} ${path}`, async () => {
    const { route: r, params } = matchRoute([...ungatedRoutes, ...routes], req.method, path);
    const body = await readBody(req);
    const user = await requireUser(req, deps);
    if (UNGATED.has(r)) return await r.run({ req, deps, user, body, isAdmin: false, partyAdmin: false }, params);
    const flags = await requireWalletEnabled(deps, user.id);
    return await r.run({ req, deps, user, body, isAdmin: flags.is_admin === true, partyAdmin: flags.party_admin === true }, params);
  });
}
