// `gateway-webhook` Edge Function (CONTRACT section 3). No JWT (deploy with verify_jwt = false).
//
//   POST /   Cashfree (GATEWAY_MODE cashfree_sandbox | cashfree_production):
//              x-webhook-timestamp, x-webhook-signature = base64(HMAC-SHA256(timestamp + raw body, secret key));
//              body {type: "PAYMENT_SUCCESS_WEBHOOK", data: {order, payment}} (other types are ignored)
//            dummy: x-gateway-signature = hex(HMAC-SHA256(GATEWAY_WEBHOOK_SECRET, raw body));
//              body {event: "payment.captured", order_id, payment_id, amount, method?}
//
// The signature is checked over the exact raw bytes before the body is parsed. A captured payment goes to
// credit_gateway_order (gateway_credit.ts), idempotent per gateway order, so retries are safe.
//
// A signed success that names our order but is not INR or has no positive amount is never credited: it is
// logged (ids only), alerted (gateway_amount_alert) and refused with 200.
//
// Answers: 200 for a credit, a replay, an ignored event and every refusal the SQL makes on purpose
// (AMOUNT_MISMATCH, NOT_FOUND, BAD_REQUEST, TOPUP_INVALID: final, alerted in SQL where it matters), so the
// gateway stops retrying. 401 bad signature, 400 malformed body, 503 not configured, 500 only for transient
// failures (the DB), which the gateway retries.

import { HttpError } from "../_shared/errors.ts";
import { gatewayFromEnv, GatewayPayloadError } from "../_shared/gateway.ts";
import { creditGatewayPayment, refuseInvalidPayment } from "../_shared/gateway_credit.ts";
import { type Deps, guard, log, matchRoute, ok, parseJsonObject, readBody, route, routePath } from "../_shared/http.ts";

export const FUNCTION_NAME = "gateway-webhook";

const routes = [
  route<{ req: Request; deps: Deps }>("POST", "/", async ({ req, deps }) => {
    const gw = gatewayFromEnv(deps.env, { fetch: deps.fetch, now: () => deps.now() });
    // Cashfree signs with its secret key; only the dummy gateway needs GATEWAY_WEBHOOK_SECRET.
    if (!gw || (gw.name === "dummy" && !deps.env.GATEWAY_WEBHOOK_SECRET)) {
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
    const r = evt.event === "invalid" ? await refuseInvalidPayment(deps.db, evt) : await creditGatewayPayment(deps.db, evt);
    if (!r.ok) return ok({ status: "refused", code: r.code });
    return ok({ status: r.status, replay: r.replay });
  }),
];

export function handle(req: Request, deps: Deps): Promise<Response> {
  const path = routePath(req.url, FUNCTION_NAME);
  return guard(`${FUNCTION_NAME} ${req.method} ${path}`, async () => {
    const { route: r, params } = matchRoute(routes, req.method, path);
    return await r.run({ req, deps }, params);
  });
}
