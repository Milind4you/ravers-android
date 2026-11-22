// `wallet` Edge Function (CONTRACT section 3). User JWT required; wallet flag gated.
//
//   POST /wallet/keys                   {public_key, platform, ts, pop_sig}
//   GET  /wallet
//   GET  /wallet/events
//   POST /wallet/topups                 {eid, amount}
//   POST /wallet/topups/{id}/complete   dummy gateway only
//   POST /wallet/admin/receive          {qr, amount, order_id, eid}  admin or party admin -> 200 APPROVED / DECLINED
//   GET  /wallet/admin/receipts         admin or party admin: own receipts, newest 50
//
// Admin routes answer 403 NOT_ADMIN unless flags_for(user).is_admin or .party_admin; SQL re-checks. Logs carry only
// receipt_id / kid / ctr / code, never the QR string.

import { b64decode, requirePop, requirePublicKey, requireUser, requireWalletEnabled } from "../_shared/auth.ts";
import { byteaArg, PG_INT4_MAX } from "../_shared/db.ts";
import { APPROVED_MESSAGE, type Code, HttpError, isCode, messageFor, REPLAY_MESSAGE } from "../_shared/errors.ts";
import { gatewayFromEnv, type GatewayAdapter } from "../_shared/gateway.ts";
import {
  type AuthUser,
  type Deps,
  expectOk,
  guard,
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
  const gw = gatewayFromEnv(deps.env);
  if (!gw) throw new HttpError("INTERNAL", "Top-ups are not available right now", 503);
  return gw;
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
    const order = await gw.createOrder(crypto.randomUUID(), amount, {
      id: user.id,
      phone: "", // Task 3 supplies the real profile phone; the dummy gateway ignores it
    });
    const r = expectOk(
      "create_topup",
      await deps.db.rpc("create_topup", {
        p_user: user.id,
        p_amount: amount,
        p_gateway: order.gateway,
        p_gateway_order_id: order.orderId,
      }),
    );
    log("info", "topup_created", { topup_id: String(r.topup_id), amount });
    return ok({ topup_id: r.topup_id, gateway: order.gateway, checkout: order.checkout });
  }),

  route("POST", "/wallet/topups/:id/complete", async ({ deps, user, body }, params) => {
    const gw = requireGateway(deps);
    if (gw.name !== "dummy") throw new HttpError("NOT_FOUND");
    parseJsonObject(body, true);
    const topupId = requireUuid(params.id, "topup id");
    const owner = expectOk("topup_owner", await deps.db.rpc("topup_owner", { p_topup: topupId }));
    // Someone else's top-up reads as missing, so ids can't be probed.
    if (typeof owner.user_id !== "string" || owner.user_id.toLowerCase() !== user.id) throw new HttpError("NOT_FOUND");
    const r = expectOk(
      "credit_topup",
      await deps.db.rpc("credit_topup", {
        p_gateway_order_id: owner.gateway_order_id as string,
        p_gateway_payment_id: `dummy_pay_${topupId}`,
        p_amount: owner.amount as number,
      }),
    );
    log("info", "topup_completed", { topup_id: topupId, status: String(r.status) });
    return ok({ status: r.status, balance: r.balance });
  }),

  route("POST", "/wallet/admin/receive", (ctx) => adminReceive(ctx)),

  route("GET", "/wallet/admin/receipts", async (ctx) => {
    requireAdmin(ctx);
    const r = expectOk("admin_receipts", await ctx.deps.db.rpc("admin_receipts", { p_admin: ctx.user.id }));
    return ok(omit(r, "ok"));
  }),
];

export function handle(req: Request, deps: Deps): Promise<Response> {
  const path = routePath(req.url, FUNCTION_NAME);
  return guard(`${FUNCTION_NAME} ${req.method} ${path}`, async () => {
    const { route: r, params } = matchRoute(routes, req.method, path);
    const body = await readBody(req);
    const user = await requireUser(req, deps);
    const flags = await requireWalletEnabled(deps, user.id);
    return await r.run({ req, deps, user, body, isAdmin: flags.is_admin === true, partyAdmin: flags.party_admin === true }, params);
  });
}
