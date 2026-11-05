// `till` Edge Function (CONTRACT section 3). User JWT + wallet flag on every route; a till
// signature (see _shared/till_sig.ts) on every route except POST /tills/register.
//
//   POST /tills/register            {eid, vendor_id, device_id, public_key, ts, pop_sig}
//   GET  /tills/sync
//   POST /payments/redeem           {qr, order_total, order_id}  -> 200 APPROVED / DECLINED
//   GET  /tills/payments?limit=20
//   POST /payments/{id}/refund      {supervisor_pin, reason}
//   POST /wallets/{id}/freeze       {reason}
//   POST /wallets/{id}/unfreeze     {reason}
//   GET  /events/{eid}/settlement
//   POST /events/{eid}/close        {force?}
//
// Logs carry only payment_id / kid / ctr / till_id / code. Never the QR string.

import { b64decode, requirePop, requirePublicKey, requireUser, requireWalletEnabled } from "../_shared/auth.ts";
import { byteaArg } from "../_shared/db.ts";
import { APPROVED_MESSAGE, type Code, HttpError, isCode, messageFor, REPLAY_MESSAGE } from "../_shared/errors.ts";
import {
  type AuthUser,
  type Deps,
  type Env,
  expectOk,
  guard,
  json,
  log,
  matchRoute,
  ok,
  omit,
  optionalString,
  parseJsonObject,
  PG_INT_MAX,
  readBody,
  requireInt,
  requireUuid,
  route,
  type Route,
  routePath,
} from "../_shared/http.ts";
import { decodeQr, QrFormatError, verifyQrSignature } from "../_shared/qr.ts";
import { type TillContext, verifyTillRequest } from "../_shared/till_sig.ts";

export const FUNCTION_NAME = "till";

/**
 * Fallback QR window. The source of truth is wallet.app_config qr_max_age_s / qr_max_future_s,
 * returned by key_for_verify (CONTRACT section 6); env QR_MAX_AGE_S / QR_MAX_FUTURE_S, then these
 * defaults, apply only when the DB does not return a usable value.
 */
export const DEFAULT_QR_MAX_AGE_S = 180;
export const DEFAULT_QR_MAX_FUTURE_S = 60;

const ORDER_ID_RE = /^[A-Za-z0-9_-]{1,64}$/;
const DEVICE_ID_RE = /^[A-Za-z0-9._:-]{1,128}$/;

interface Ctx {
  req: Request;
  deps: Deps;
  user: AuthUser;
  body: Uint8Array;
  path: string;
}

function envSeconds(env: Env, key: string, dflt: number): number {
  const v = env[key];
  if (v === undefined || v === "") return dflt;
  if (!/^\d{1,6}$/.test(v)) throw new Error(`${key} must be a non-negative integer number of seconds`);
  return Number(v);
}

/**
 * Largest usable QR window value, in seconds. The same bound applies to the env values (1-6 digits)
 * and in SQL (wallet_private.cfg_int_or_null: ^[0-9]{1,6}$), so a value the DB returns is never
 * silently dropped here.
 */
export const MAX_QR_WINDOW_S = 999_999;

function dbSeconds(fromDb: Record<string, unknown>, key: "qr_max_age_s" | "qr_max_future_s"): number | undefined {
  const v = fromDb[key];
  if (typeof v === "number" && Number.isSafeInteger(v) && v >= 0 && v <= MAX_QR_WINDOW_S) return v;
  // key_for_verify always sends both keys; null means the app_config row is missing or unusable.
  // Either way the env / default fallback is a misconfiguration worth seeing in the logs.
  if (Object.hasOwn(fromDb, key)) {
    log("warn", "qr_window_config_fallback", { key, reason: v === null ? "missing_or_invalid" : "out_of_range" });
  }
  return undefined;
}

/** QR window: app_config values from key_for_verify first, then env, then the defaults. */
export function qrWindow(
  env: Env,
  fromDb: { qr_max_age_s?: unknown; qr_max_future_s?: unknown } = {},
): { maxAge: number; maxFuture: number } {
  const db = fromDb as Record<string, unknown>;
  return {
    maxAge: dbSeconds(db, "qr_max_age_s") ?? envSeconds(env, "QR_MAX_AGE_S", DEFAULT_QR_MAX_AGE_S),
    maxFuture: dbSeconds(db, "qr_max_future_s") ?? envSeconds(env, "QR_MAX_FUTURE_S", DEFAULT_QR_MAX_FUTURE_S),
  };
}

function declined(code: Code): Response {
  return json(200, { ok: true, status: "DECLINED", code, message: messageFor(code) });
}

type Ids = { kid?: number; ctr?: number };

function approved(tillId: string, ids: Ids, res: Record<string, unknown>): Response {
  const replay = res.replay === true;
  log("info", replay ? "redeem_replayed" : "redeem_approved", {
    till_id: tillId,
    payment_id: String(res.payment_id),
    ...ids,
  });
  return ok({
    status: "APPROVED",
    payment_id: res.payment_id,
    amount: res.amount,
    balance: res.balance,
    replay,
    message: replay ? REPLAY_MESSAGE : APPROVED_MESSAGE,
  });
}

/**
 * Records an edge-level decline in decline_log via wallet_svc_log_decline, so the per-till burst
 * alert sees it (CONTRACT section 6). Best effort: a failure here never changes the response.
 */
async function recordDecline(deps: Deps, tillId: string, code: Code): Promise<void> {
  try {
    const r = await deps.db.rpc("log_decline", { p_till: tillId, p_code: code });
    if ((r as { ok?: unknown } | null)?.ok !== true) log("warn", "log_decline_rejected", { till_id: tillId, code });
  } catch (e) {
    log("error", "log_decline_failed", { till_id: tillId, code, error: e instanceof Error ? e.name : "non-error thrown" });
  }
}

type Replay = { approved?: Record<string, unknown>; code?: Code };

/**
 * "Retries after commit" (CONTRACT section 6): the outcome of a committed redeem of this exact
 * signed QR (kid, ctr, amt) at this till for this order, or {} when there is none. Only called for
 * a signature-valid QR. find_replay gets the signed amount, so a (kid, ctr) stored with another
 * amount is CODE_USED, never "Already paid". A found payment is only replayed when the signed
 * amount still equals the till's order_total (otherwise AMOUNT_MISMATCH, exactly as a retry inside
 * the window would get): the till's order may have grown since, and must not read as paid.
 */
async function replayOutcome(
  ctx: Ctx,
  tillId: string,
  q: { kid: number; ctr: number; amt: number },
  orderTotal: number,
  orderId: string,
): Promise<Replay> {
  const ids = { kid: q.kid, ctr: q.ctr };
  const found = await ctx.deps.db.rpc("find_replay", {
    p_till: tillId,
    p_user: ctx.user.id,
    p_kid: q.kid,
    p_ctr: q.ctr,
    p_order_id: orderId,
    p_amount: q.amt,
  });
  const f = (found !== null && typeof found === "object" ? found : {}) as Record<string, unknown>;
  if (f.ok !== true) {
    log("error", "find_replay_unexpected", { till_id: tillId, ...ids });
    return {};
  }
  if (f.found !== true) return {};
  if (q.amt !== orderTotal) return { code: "AMOUNT_MISMATCH" };
  switch (f.status) {
    case "APPROVED":
      if (f.amount === q.amt) return { approved: f };
      // Never "Already paid" for an amount other than the signed one.
      log("error", "find_replay_amount_mismatch", { till_id: tillId, payment_id: String(f.payment_id), ...ids });
      return { code: "CODE_USED" };
    case "REVERSED":
      return { code: "ALREADY_REVERSED" };
    case "CODE_USED":
      return { code: "CODE_USED" };
    default:
      log("error", "find_replay_unexpected", { till_id: tillId, ...ids });
      return {};
  }
}

/**
 * Redeem pipeline (CONTRACT sections 3, 5 and 6). Business outcomes are 200.
 *
 *   1. decode                                   -> BAD_QR
 *   2. key_for_verify(kid), missing             -> WALLET_FROZEN
 *   3. signature                                -> BAD_SIGNATURE
 *   4. eid outside int4                         -> WRONG_EVENT
 *   5. key/wallet not active or wid mismatch, or outside the app_config QR window: first
 *      replayOutcome (find_replay(till, user, kid, ctr, order, amt)), otherwise
 *                                               -> WALLET_FROZEN / EXPIRED
 *   6. amt != order_total                       -> AMOUNT_MISMATCH
 *   7. order_id format                          -> 400
 *   8. wallet_svc_redeem. A WALLET_FROZEN from SQL (the wallet was frozen after step 2) also gets
 *      the replay lookup first, so a retry of a committed payment keeps its approval.
 *
 * Declines decided here (not by SQL) are also recorded with wallet_svc_log_decline.
 */
async function redeem(ctx: Ctx, till: TillContext): Promise<Response> {
  const { deps, user } = ctx;
  const b = parseJsonObject(ctx.body);
  if (typeof b.qr !== "string") throw new HttpError("BAD_REQUEST", "qr required");
  const orderTotal = requireInt(b.order_total, "order_total", 1, Number.MAX_SAFE_INTEGER);
  const orderId = typeof b.order_id === "string" && ORDER_ID_RE.test(b.order_id) ? b.order_id : null;
  const tillId = till.till_id;
  const decline = async (code: Code, f: Ids = {}) => {
    log("info", "redeem_declined", { till_id: tillId, kid: f.kid, ctr: f.ctr, code });
    await recordDecline(deps, tillId, code);
    return declined(code);
  };

  // 1. Strict decode.
  let q;
  try {
    q = decodeQr(b.qr);
  } catch (e) {
    if (e instanceof QrFormatError) return await decline("BAD_QR");
    throw e;
  }
  const ids = { kid: q.kid, ctr: q.ctr };

  // 2. Key by kid. Nothing to verify against without it.
  const key = await deps.db.rpc("key_for_verify", { p_kid: q.kid });
  if (key === null || typeof key !== "object" || (key as { ok?: unknown }).ok !== true) {
    if ((key as { code?: unknown } | null)?.code !== "WALLET_FROZEN") log("error", "key_for_verify_unexpected", ids);
    return await decline("WALLET_FROZEN", ids);
  }
  const k = key as Record<string, unknown>;

  // 3. Signature (also for a revoked key / frozen wallet: the replay lookup below needs proof that
  //    the payer really signed this (kid, ctr)).
  const pub = b64decode(k.public_key_b64);
  if (!pub || !(await verifyQrSignature(pub, q.signed, q.sig))) return await decline("BAD_SIGNATURE", ids);

  // 4. A signed eid that cannot be an event id (int4) is for another event, never a 500.
  if (q.eid > PG_INT_MAX) return await decline("WRONG_EVENT", ids);

  // 5. Key / wallet state and time window (ts is server-corrected by the payer app). Before
  //    declining a signature-valid QR, return the original outcome of a committed redeem of this
  //    exact (kid, ctr) at this till for this order, so a late retry is not told "expired".
  const frozen = k.status !== "active" || (k.wallet_status !== undefined && k.wallet_status !== "active") ||
    typeof k.wallet_id !== "string" || k.wallet_id.toLowerCase() !== q.wid;
  const { maxAge, maxFuture } = qrWindow(deps.env, k);
  const nowS = Math.floor(deps.now() / 1000);
  const expired = nowS - q.ts > maxAge || q.ts - nowS > maxFuture;
  if (frozen || expired) {
    if (orderId !== null) {
      const r = await replayOutcome(ctx, tillId, q, orderTotal, orderId);
      if (r.approved) return approved(tillId, ids, r.approved);
      if (r.code) return await decline(r.code, ids);
    }
    return await decline(frozen ? "WALLET_FROZEN" : "EXPIRED", ids);
  }

  // 6. Amount must equal the till's order total.
  if (q.amt !== orderTotal) return await decline("AMOUNT_MISMATCH", ids);

  // 7. Order id.
  if (orderId === null) {
    throw new HttpError("BAD_REQUEST", "order_id must be 1-64 characters [A-Za-z0-9_-]");
  }

  // 8. Live debit. SQL records its own declines in decline_log.
  const r = await deps.db.rpc("redeem", {
    p_till: tillId,
    p_user: user.id,
    p_kid: q.kid,
    p_ctr: q.ctr,
    p_wid: q.wid,
    p_eid: q.eid,
    p_amount: q.amt,
    p_order_id: orderId,
    p_signed_ts: q.ts,
  });
  const res = (r !== null && typeof r === "object" ? r : {}) as Record<string, unknown>;
  if (res.ok === true && res.status === "APPROVED") return approved(tillId, ids, res);
  if (res.ok === false && isCode(res.code)) {
    if (res.code === "BAD_REQUEST") throw new HttpError("BAD_REQUEST");
    if (res.code === "WALLET_FROZEN") {
      // SQL checks wallet/key state (its step 4) before the (kid, ctr) replay (its step 6), so a
      // freeze that lands between key_for_verify and this call would turn the retry of a committed
      // payment into WALLET_FROZEN. SQL has already logged its decline: nothing is logged again.
      const rp = await replayOutcome(ctx, tillId, q, orderTotal, orderId);
      if (rp.approved) return approved(tillId, ids, rp.approved);
      if (rp.code) {
        log("info", "redeem_declined", { till_id: tillId, ...ids, code: rp.code });
        return declined(rp.code);
      }
    }
    log("info", "redeem_declined", { till_id: tillId, ...ids, code: res.code });
    return declined(res.code);
  }
  log("error", "redeem_unexpected_result", { till_id: tillId, ...ids });
  throw new HttpError("INTERNAL");
}

type TillRun = (ctx: Ctx, till: TillContext, params: Record<string, string>) => Promise<Response>;

/** Wraps a route that needs a verified till signature. */
function signed(run: TillRun): Route<Ctx>["run"] {
  return async (ctx, params) => {
    const till = await verifyTillRequest(ctx.req, ctx.path, ctx.body, ctx.user.id, ctx.deps);
    return run(ctx, till, params);
  };
}

const routes: Route<Ctx>[] = [
  route("POST", "/tills/register", async ({ deps, user, body }) => {
    const b = parseJsonObject(body);
    const eid = requireInt(b.eid, "eid", 1, PG_INT_MAX);
    const vendor = requireUuid(b.vendor_id, "vendor_id");
    if (typeof b.device_id !== "string" || !DEVICE_ID_RE.test(b.device_id)) {
      throw new HttpError("BAD_REQUEST", "Invalid device_id");
    }
    const pub = requirePublicKey(b.public_key);
    await requirePop(pub, `RVRTILL1|${user.id}|${b.device_id}|${b.ts}`, b.ts, b.pop_sig, deps.now());
    const r = expectOk(
      "register_till",
      await deps.db.rpc("register_till", {
        p_user: user.id,
        p_eid: eid,
        p_vendor: vendor,
        p_device_id: b.device_id,
        p_public_key: byteaArg(pub),
      }),
    );
    log("info", "till_registered", { till_id: String(r.till_id), eid });
    return ok({ till_id: r.till_id, server_time_ms: deps.now() });
  }),

  route("GET", "/tills/sync", signed(async ({ deps, user }, till) => {
    const r = expectOk("till_sync", await deps.db.rpc("till_sync", { p_till: till.till_id, p_user: user.id }));
    return ok(omit(r, "ok"));
  })),

  route("POST", "/payments/redeem", signed((ctx, till) => redeem(ctx, till))),

  route("GET", "/tills/payments", signed(async ({ req, deps, user }, till) => {
    const raw = new URL(req.url).searchParams.get("limit");
    let limit = 20;
    if (raw !== null) {
      if (!/^\d{1,3}$/.test(raw)) throw new HttpError("BAD_REQUEST", "Invalid limit");
      limit = requireInt(Number(raw), "limit", 1, 100);
    }
    const r = expectOk(
      "till_payments",
      await deps.db.rpc("till_payments", { p_till: till.till_id, p_user: user.id, p_limit: limit }),
    );
    return ok(omit(r, "ok"));
  })),

  route("POST", "/payments/:id/refund", signed(async ({ deps, user, body }, till, params) => {
    const payment = requireUuid(params.id, "payment id");
    const b = parseJsonObject(body);
    if (typeof b.supervisor_pin !== "string" || b.supervisor_pin.length < 1 || b.supervisor_pin.length > 64) {
      throw new HttpError("BAD_REQUEST", "supervisor_pin required");
    }
    const reason = optionalString(b.reason, "reason", 500);
    const r = expectOk(
      "reverse_payment",
      await deps.db.rpc("reverse_payment", {
        p_till: till.till_id,
        p_user: user.id,
        p_payment: payment,
        p_pin: b.supervisor_pin,
        p_reason: reason,
      }),
    );
    log("info", "payment_reversed", { till_id: till.till_id, payment_id: payment });
    return ok(omit(r, "ok"));
  })),

  ...(["freeze", "unfreeze"] as const).map((action) =>
    route<Ctx>("POST", `/wallets/:id/${action}`, signed(async ({ deps, user, body }, till, params) => {
      const wallet = requireUuid(params.id, "wallet id");
      const b = parseJsonObject(body, true);
      const reason = optionalString(b.reason, "reason", 500);
      const fn = action === "freeze" ? "freeze_wallet" : "unfreeze_wallet";
      const r = expectOk(fn, await deps.db.rpc(fn, { p_user: user.id, p_wallet: wallet, p_reason: reason }));
      log("info", `wallet_${action}`, { till_id: till.till_id, wallet_id: wallet });
      return ok(omit(r, "ok"));
    }))
  ),

  route("GET", "/events/:eid/settlement", signed(async ({ deps, user }, _till, params) => {
    const eid = parseEid(params.eid);
    const r = expectOk("settlement", await deps.db.rpc("settlement", { p_user: user.id, p_eid: eid }));
    return ok(omit(r, "ok"));
  })),

  route("POST", "/events/:eid/close", signed(async ({ deps, user, body }, till, params) => {
    const eid = parseEid(params.eid);
    const b = parseJsonObject(body, true);
    if (b.force !== undefined && typeof b.force !== "boolean") throw new HttpError("BAD_REQUEST", "Invalid force");
    const r = expectOk(
      "close_event",
      await deps.db.rpc("close_event", { p_user: user.id, p_eid: eid, p_force: b.force === true }),
    );
    log("info", "event_close", { till_id: till.till_id, eid });
    return ok(omit(r, "ok"));
  })),
];

function parseEid(s: string): number {
  if (!/^[1-9]\d{0,9}$/.test(s)) throw new HttpError("BAD_REQUEST", "Invalid eid");
  return requireInt(Number(s), "eid", 1, PG_INT_MAX);
}

export function handle(req: Request, deps: Deps): Promise<Response> {
  const path = routePath(req.url, FUNCTION_NAME);
  return guard(`${FUNCTION_NAME} ${req.method} ${path}`, async () => {
    const { route: r, params } = matchRoute(routes, req.method, path);
    const body = await readBody(req);
    const user = await requireUser(req, deps);
    await requireWalletEnabled(deps, user.id);
    return await r.run({ req, deps, user, body, path }, params);
  });
}
