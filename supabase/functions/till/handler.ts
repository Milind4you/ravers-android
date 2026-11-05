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

/** Defaults match wallet.app_config qr_max_age_s / qr_max_future_s. */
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

export function qrWindow(env: Env): { maxAge: number; maxFuture: number } {
  return {
    maxAge: envSeconds(env, "QR_MAX_AGE_S", DEFAULT_QR_MAX_AGE_S),
    maxFuture: envSeconds(env, "QR_MAX_FUTURE_S", DEFAULT_QR_MAX_FUTURE_S),
  };
}

function declined(code: Code): Response {
  return json(200, { ok: true, status: "DECLINED", code, message: messageFor(code) });
}

/** Redeem pipeline (CONTRACT section 3 + section 5). Business outcomes are 200. */
async function redeem(ctx: Ctx, till: TillContext): Promise<Response> {
  const { deps, user } = ctx;
  const b = parseJsonObject(ctx.body);
  if (typeof b.qr !== "string") throw new HttpError("BAD_REQUEST", "qr required");
  const orderTotal = requireInt(b.order_total, "order_total", 1, Number.MAX_SAFE_INTEGER);
  const tillId = till.till_id;
  const decline = (code: Code, f: { kid?: number; ctr?: number } = {}) => {
    log("info", "redeem_declined", { till_id: tillId, kid: f.kid, ctr: f.ctr, code });
    return declined(code);
  };

  // 1. Strict decode.
  let q;
  try {
    q = decodeQr(b.qr);
  } catch (e) {
    if (e instanceof QrFormatError) return decline("BAD_QR");
    throw e;
  }
  const ids = { kid: q.kid, ctr: q.ctr };

  // 2. Key by kid: missing, revoked, frozen wallet or a key of another wallet -> WALLET_FROZEN.
  const key = await deps.db.rpc("key_for_verify", { p_kid: q.kid });
  if (key === null || typeof key !== "object" || (key as { ok?: unknown }).ok !== true) {
    if ((key as { code?: unknown } | null)?.code !== "WALLET_FROZEN") log("error", "key_for_verify_unexpected", ids);
    return decline("WALLET_FROZEN", ids);
  }
  const k = key as Record<string, unknown>;
  if (
    k.status !== "active" || (k.wallet_status !== undefined && k.wallet_status !== "active") ||
    typeof k.wallet_id !== "string" || k.wallet_id.toLowerCase() !== q.wid
  ) {
    return decline("WALLET_FROZEN", ids);
  }

  // 3. Signature.
  const pub = b64decode(k.public_key_b64);
  if (!pub || !(await verifyQrSignature(pub, q.signed, q.sig))) return decline("BAD_SIGNATURE", ids);

  // 4. Time window (ts is server-corrected by the payer app).
  const { maxAge, maxFuture } = qrWindow(deps.env);
  const nowS = Math.floor(deps.now() / 1000);
  if (nowS - q.ts > maxAge || q.ts - nowS > maxFuture) return decline("EXPIRED", ids);

  // 5. Amount must equal the till's order total.
  if (q.amt !== orderTotal) return decline("AMOUNT_MISMATCH", ids);

  // 6. Order id.
  if (typeof b.order_id !== "string" || !ORDER_ID_RE.test(b.order_id)) {
    throw new HttpError("BAD_REQUEST", "order_id must be 1-64 characters [A-Za-z0-9_-]");
  }

  // 7. Live debit.
  const r = await deps.db.rpc("redeem", {
    p_till: tillId,
    p_user: user.id,
    p_kid: q.kid,
    p_ctr: q.ctr,
    p_wid: q.wid,
    p_eid: q.eid,
    p_amount: q.amt,
    p_order_id: b.order_id,
    p_signed_ts: q.ts,
  });
  const res = (r !== null && typeof r === "object" ? r : {}) as Record<string, unknown>;
  if (res.ok === true && res.status === "APPROVED") {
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
  if (res.ok === false && isCode(res.code)) {
    if (res.code === "BAD_REQUEST") throw new HttpError("BAD_REQUEST");
    return decline(res.code, ids);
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
