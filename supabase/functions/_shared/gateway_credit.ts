// The one path from a captured gateway payment to credit_gateway_order (202611220012), shared by the
// gateway-webhook and POST /checkout/{gateway_order_id}/confirm.
//
// credit_gateway_order takes whole rupees (bigint). An amount the gateway reports that is not a whole
// positive number is never rounded into a credit: gateway_amount_alert (202611220013) records the same
// 'gateway_amount_mismatch' alert and answers AMOUNT_MISMATCH.

import type { InvalidPayment, PaymentMethod } from "./gateway.ts";
import { type Db, log } from "./http.ts";

export interface CapturedPayment {
  orderId: string;
  paymentId: string;
  amount: number;
  method?: PaymentMethod;
}

/** A credit answer: ok (paid / replay) or a refusal the SQL made on purpose (a code). */
export type CreditResult =
  | { ok: true; replay: boolean; status: string; kind?: string; balance?: number }
  | { ok: false; code: string };

export class CreditUnexpectedError extends Error {
  constructor(fn: string) {
    super(`${fn}: unexpected result`);
    this.name = "CreditUnexpectedError";
  }
}

function asResult(fn: string, r: unknown): CreditResult {
  const o = (r !== null && typeof r === "object" ? r : {}) as Record<string, unknown>;
  if (o.ok === true && typeof o.status === "string") {
    return {
      ok: true,
      replay: o.replay === true,
      status: o.status,
      kind: typeof o.kind === "string" ? o.kind : undefined,
      balance: typeof o.balance === "number" ? o.balance : undefined,
    };
  }
  if (o.ok === false && typeof o.code === "string") return { ok: false, code: o.code };
  throw new CreditUnexpectedError(fn);
}

/** Credits a captured payment once. Throws only on a DB failure or an unexpected result (retryable). */
export async function creditGatewayPayment(db: Db, p: CapturedPayment): Promise<CreditResult> {
  const ids = { gateway_order_id: p.orderId, payment_id: p.paymentId };
  if (!Number.isSafeInteger(p.amount) || p.amount <= 0) {
    log("error", "gateway_amount_not_whole", ids);
    return asResult(
      "gateway_amount_alert",
      await db.rpc("gateway_amount_alert", {
        p_gateway_order_id: p.orderId,
        p_payment_id: p.paymentId,
        p_paid_amount: p.amount,
        p_currency: "INR", // captured payments are INR (parseWebhook / getOrder check it)
      }),
    );
  }
  const r = asResult(
    "credit_gateway_order",
    await db.rpc("credit_gateway_order", {
      p_gateway_order_id: p.orderId,
      p_payment_id: p.paymentId,
      p_amount: p.amount,
      p_method: p.method ?? null,
    }),
  );
  if (r.ok) log("info", r.replay ? "gateway_credit_replay" : "gateway_credit", { ...ids, status: r.status });
  else log(r.code === "NOT_FOUND" ? "warn" : "error", "gateway_credit_refused", { ...ids, code: r.code });
  return r;
}

/**
 * A signed payment that names our order but cannot be credited (not INR, amount missing or not positive):
 * logged with ids only, alerted through gateway_amount_alert, answered as a refusal. Never credited.
 */
export async function refuseInvalidPayment(db: Db, p: InvalidPayment): Promise<CreditResult> {
  log("error", "webhook_invalid_payment", { gateway_order_id: p.orderId, payment_id: p.paymentId, currency: p.currency });
  return asResult(
    "gateway_amount_alert",
    await db.rpc("gateway_amount_alert", {
      p_gateway_order_id: p.orderId,
      p_payment_id: p.paymentId,
      p_paid_amount: p.amount,
      p_currency: p.currency,
    }),
  );
}
