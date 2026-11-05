// `wallet` Edge Function (CONTRACT section 3). User JWT required; wallet flag gated.
//
//   POST /wallet/keys                   {public_key, platform, ts, pop_sig}
//   GET  /wallet
//   GET  /wallet/events
//   POST /wallet/topups                 {eid, amount}
//   POST /wallet/topups/{id}/complete   dummy gateway only

import { requirePop, requirePublicKey, requireUser, requireWalletEnabled } from "../_shared/auth.ts";
import { byteaArg } from "../_shared/db.ts";
import { HttpError } from "../_shared/errors.ts";
import { gatewayFromEnv, type GatewayAdapter } from "../_shared/gateway.ts";
import {
  type AuthUser,
  type Deps,
  expectOk,
  guard,
  log,
  matchRoute,
  ok,
  omit,
  parseJsonObject,
  PG_INT_MAX,
  readBody,
  requireInt,
  requireUuid,
  route,
  type Route,
  routePath,
} from "../_shared/http.ts";

export const FUNCTION_NAME = "wallet";

interface Ctx {
  req: Request;
  deps: Deps;
  user: AuthUser;
  body: Uint8Array;
}

function requireGateway(deps: Deps): GatewayAdapter {
  const gw = gatewayFromEnv(deps.env);
  if (!gw) throw new HttpError("INTERNAL", "Top-ups are not available right now", 503);
  return gw;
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
    const eid = requireInt(b.eid, "eid", 1, PG_INT_MAX);
    const amount = requireInt(b.amount, "amount", 1, Number.MAX_SAFE_INTEGER);
    const order = await gw.createOrder(crypto.randomUUID(), amount);
    const r = expectOk(
      "create_topup",
      await deps.db.rpc("create_topup", {
        p_user: user.id,
        p_eid: eid,
        p_amount: amount,
        p_gateway: order.gateway,
        p_gateway_order_id: order.orderId,
      }),
    );
    log("info", "topup_created", { topup_id: String(r.topup_id), eid, amount });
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
];

export function handle(req: Request, deps: Deps): Promise<Response> {
  const path = routePath(req.url, FUNCTION_NAME);
  return guard(`${FUNCTION_NAME} ${req.method} ${path}`, async () => {
    const { route: r, params } = matchRoute(routes, req.method, path);
    const body = await readBody(req);
    const user = await requireUser(req, deps);
    await requireWalletEnabled(deps, user.id);
    return await r.run({ req, deps, user, body }, params);
  });
}
