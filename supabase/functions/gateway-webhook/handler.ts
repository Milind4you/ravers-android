// `gateway-webhook` Edge Function (CONTRACT section 3). No JWT (deploy with verify_jwt = false).
//
//   POST /        Cashfree (GATEWAY_MODE cashfree_sandbox | cashfree_production):
//                   x-webhook-timestamp, x-webhook-signature = base64(HMAC-SHA256(timestamp + raw body, secret key));
//                   body {type: "PAYMENT_SUCCESS_WEBHOOK", data: {order, payment}} (other types are ignored)
//                 dummy: x-gateway-signature = hex(HMAC-SHA256(GATEWAY_WEBHOOK_SECRET, raw body));
//                   body {event: "payment.captured", order_id, payment_id, amount, method?}
//   POST /check   the database's own 5-minute job (202612200033), with its key in x-check-key: asks Cashfree about
//                 the unpaid orders that are due and credits the paid ones, for when both the phone and the webhook
//                 missed a payment; and has Cashfree send back the payments that bought nothing (202612200034).
//                 Answers {checked, paid, refunded, errors}; 401 without the key.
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

import { GatewayOrderNotFoundError, GatewayRequestError } from "../_shared/cashfree.ts";
import { HttpError } from "../_shared/errors.ts";
import { type GatewayAdapter, gatewayFromEnv, GatewayPayloadError, type RefundState } from "../_shared/gateway.ts";
import { creditGatewayPayment, refuseInvalidPayment } from "../_shared/gateway_credit.ts";
import { type Deps, expectOk, guard, log, matchRoute, ok, parseJsonObject, readBody, route, routePath } from "../_shared/http.ts";

export const FUNCTION_NAME = "gateway-webhook";

/** One /check run: orders at most (and refunds at most), asked side by side, and how long Cashfree may take for one answer. */
const CHECK_LIMIT = 50;
const CHECK_PARALLEL = 10;
const CHECK_TIMEOUT_MS = 10_000;

/**
 * Asks the gateway about one unpaid order; a payment is credited (once) like the webhook's. Returns whether it is
 * paid now. The order is marked checked only when all of it worked, so after any error the next run asks again.
 */
async function checkOrder(deps: Deps, gw: GatewayAdapter, orderId: string): Promise<boolean> {
  let paid = false;
  try {
    const s = await gw.fetchOrder(orderId);
    if (s.status === "PAID" && s.paymentId) {
      const r = await creditGatewayPayment(deps.db, { orderId, paymentId: s.paymentId, amount: s.amount, method: s.method });
      paid = r.ok;
    }
  } catch (e) {
    if (!(e instanceof GatewayOrderNotFoundError)) throw e; // unknown at the gateway: never paid
  }
  expectOk("gateway_check_done", await deps.db.rpc("gateway_check_done", { p_gateway_order_id: orderId }));
  return paid;
}

/** A payment that bought nothing, as claim_gateway_checks hands it out. `sent`: Cashfree already has its refund. */
interface DueRefund {
  order_id: string;
  amount: number;
  sent: boolean;
}

/**
 * Has the gateway send the payment back, or asks how that is going, and writes the answer down. Returns whether the
 * money is back. Without an answer this throws and nothing is written down, so a later run tries again.
 */
async function checkRefund(deps: Deps, gw: GatewayAdapter, r: DueRefund): Promise<boolean> {
  let state: RefundState | "refused";
  let status: number | undefined;
  try {
    state = r.sent ? await gw.fetchRefund(r.order_id) : await gw.refundOrder(r.order_id, r.amount);
  } catch (e) {
    if (!(e instanceof GatewayRequestError && e.refused)) throw e;
    state = "refused"; // a person is alerted, and it is tried again
    status = e.status;
  }
  expectOk("gateway_refund_result", await deps.db.rpc("gateway_refund_result", { p_gateway_order_id: r.order_id, p_status: state }));
  log(state === "refused" || state === "cancelled" ? "warn" : "info", "gateway_refund", { gateway_order_id: r.order_id, state, status });
  return state === "done";
}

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

  route<{ req: Request; deps: Deps }>("POST", "/check", async ({ req, deps }) => {
    const send = deps.fetch ?? fetch;
    const gw = gatewayFromEnv(deps.env, {
      fetch: (input, init) => send(input, { ...init, signal: AbortSignal.timeout(CHECK_TIMEOUT_MS) }),
      now: () => deps.now(),
    });
    if (!gw || gw.name === "dummy") throw new HttpError("INTERNAL", "Gateway not configured", 503);
    const claimed = expectOk(
      "claim_gateway_checks",
      await deps.db.rpc("claim_gateway_checks", { p_key: req.headers.get("x-check-key"), p_limit: CHECK_LIMIT }),
    );
    const n = { checked: 0, paid: 0, refunded: 0, errors: 0 };
    const due = [
      ...(claimed.orders as string[]).map((id) => ({
        id,
        run: async () => {
          if (await checkOrder(deps, gw, id)) n.paid++;
          n.checked++;
        },
      })),
      ...((claimed.refunds ?? []) as DueRefund[]).map((r) => ({ // none from a database without 202612200034
        id: r.order_id,
        run: async () => {
          if (await checkRefund(deps, gw, r)) n.refunded++;
        },
      })),
    ];
    await Promise.all(Array.from({ length: CHECK_PARALLEL }, async () => {
      for (let job = due.shift(); job !== undefined; job = due.shift()) {
        try {
          await job.run();
        } catch (e) {
          n.errors++;
          log("error", "gateway_check_failed", { gateway_order_id: job.id, error: e instanceof Error ? e.name : "non-error thrown" });
        }
      }
    }));
    log("info", "gateway_check", n);
    return ok(n);
  }),
];

export function handle(req: Request, deps: Deps): Promise<Response> {
  const path = routePath(req.url, FUNCTION_NAME);
  return guard(`${FUNCTION_NAME} ${req.method} ${path}`, async () => {
    const { route: r, params } = matchRoute(routes, req.method, path);
    return await r.run({ req, deps }, params);
  });
}
