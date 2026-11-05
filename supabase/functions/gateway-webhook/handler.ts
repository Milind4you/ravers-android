// `gateway-webhook` Edge Function (CONTRACT section 3). No JWT (deploy with verify_jwt = false).
//
//   POST /   header x-gateway-signature: hex(HMAC-SHA256(GATEWAY_WEBHOOK_SECRET, raw body))
//            body {event:"payment.captured", order_id, payment_id, amount}
//
// The signature is checked over the exact raw bytes before the body is parsed. Crediting is
// idempotent in SQL (credit_topup), so gateway retries are safe.

import { HttpError } from "../_shared/errors.ts";
import { gatewayFromEnv, GatewayPayloadError } from "../_shared/gateway.ts";
import { type Deps, expectOk, guard, log, matchRoute, ok, parseJsonObject, readBody, route, routePath } from "../_shared/http.ts";

export const FUNCTION_NAME = "gateway-webhook";

const routes = [
  route<{ req: Request; deps: Deps }>("POST", "/", async ({ req, deps }) => {
    const gw = gatewayFromEnv(deps.env);
    if (!gw || !deps.env.GATEWAY_WEBHOOK_SECRET) {
      throw new HttpError("INTERNAL", "Gateway not configured", 503);
    }
    const raw = await readBody(req);
    if (!(await gw.verifyWebhook(raw, req.headers))) {
      log("warn", "webhook_bad_signature", {});
      throw new HttpError("UNAUTHENTICATED", "Bad signature");
    }
    let evt;
    try {
      evt = gw.parseWebhook(parseJsonObject(raw));
    } catch (e) {
      if (e instanceof GatewayPayloadError) throw new HttpError("BAD_REQUEST", "Malformed webhook");
      throw e;
    }
    if (evt.event === "ignored") return ok({ status: "ignored" });
    const r = expectOk(
      "credit_topup",
      await deps.db.rpc("credit_topup", {
        p_gateway_order_id: evt.orderId,
        p_gateway_payment_id: evt.paymentId,
        p_amount: evt.amount,
      }),
    );
    log("info", "webhook_credit", { topup_id: String(r.topup_id), status: String(r.status) });
    return ok({ status: r.status });
  }),
];

export function handle(req: Request, deps: Deps): Promise<Response> {
  const path = routePath(req.url, FUNCTION_NAME);
  return guard(`${FUNCTION_NAME} ${req.method} ${path}`, async () => {
    const { route: r, params } = matchRoute(routes, req.method, path);
    return await r.run({ req, deps }, params);
  });
}
