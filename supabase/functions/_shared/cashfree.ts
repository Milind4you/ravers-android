// Cashfree Payment Gateway adapter (plain fetch, no SDK).
//
// Docs used (checked 22 Nov 2026):
//   API version  x-api-version: 2026-01-01  (latest on the Create Order page)
//   Create Order https://www.cashfree.com/docs/api-reference/payments/latest/orders/create-order
//   Webhooks     https://www.cashfree.com/docs/api-reference/payments/latest/payments/webhooks
//   Signature    https://www.cashfree.com/docs/payments/online/webhooks/signature-verification
//                x-webhook-signature = base64(HMAC-SHA256(x-webhook-timestamp + rawBody, secretKey))
//   Refunds      https://www.cashfree.com/docs/api-reference/payments/latest/refunds/create-refund and get-refund
//                (checked 20 Dec 2026)

import {
  GatewayPayloadError,
  type GatewayAdapter,
  type GatewayCustomer,
  type GatewayOrder,
  type GatewayOrderStatus,
  type ParsedWebhook,
  type PaymentMethod,
  type RefundState,
  type ResumedOrder,
  type ResumeOptions,
  timingSafeEqual,
} from "./gateway.ts";

export const CASHFREE_API_VERSION = "2026-01-01";
export const CASHFREE_HOSTS = {
  SANDBOX: "https://sandbox.cashfree.com/pg",
  PRODUCTION: "https://api.cashfree.com/pg",
} as const;
export type CashfreeEnvironment = keyof typeof CASHFREE_HOSTS;

export const ORDER_EXPIRY_MS = 30 * 60 * 1000;
/** Webhooks older (or further in the future) than this are rejected as replays. */
export const WEBHOOK_MAX_AGE_MS = 5 * 60 * 1000;

/** Cashfree reports 404 when an order id is unknown (e.g. never created). */
export class GatewayOrderNotFoundError extends Error {
  constructor(orderId: string) {
    super(`gateway order not found: ${orderId}`);
    this.name = "GatewayOrderNotFoundError";
  }
}

/** Cashfree answered with an error status or an unusable body. */
export class GatewayRequestError extends Error {
  constructor(message: string, readonly status?: number) {
    super(message);
    this.name = "GatewayRequestError";
  }

  /** Cashfree said no (4xx). Anything else is no answer, and so is a 429 (asked too fast). */
  get refused(): boolean {
    return this.status !== undefined && this.status >= 400 && this.status < 500 && this.status !== 429;
  }
}

/** Maps Cashfree's payment_group onto upi | card | netbanking | wallet (unknown -> wallet). */
export function methodFromPaymentGroup(group: unknown): PaymentMethod {
  const g = typeof group === "string" ? group.toLowerCase() : "";
  if (g === "upi") return "upi";
  if (g === "net_banking" || g === "netbanking") return "netbanking";
  if (g === "credit_card" || g === "debit_card" || g === "prepaid_card" || g === "card") return "card";
  return "wallet"; // wallet, paylater, emi, cardless_emi, bank_transfer, anything new
}

const ORDER_ID_RE = /^[A-Za-z0-9_-]{1,45}$/;
const PAYMENT_ID_RE = /^[A-Za-z0-9_.:-]{1,128}$/;

export interface CashfreeConfig {
  appId: string;
  secretKey: string;
  environment: CashfreeEnvironment;
  /** Public URL of the gateway-webhook function (Cashfree posts payment events here). */
  notifyUrl: string;
  fetch?: typeof fetch;
  now?: () => number;
}

function base64(bytes: Uint8Array): string {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s);
}

async function hmacSha256Base64(secret: string, data: Uint8Array): Promise<string> {
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  return base64(new Uint8Array(await crypto.subtle.sign("HMAC", key, new Uint8Array(data))));
}

function asRecord(v: unknown): Record<string, unknown> | null {
  return v !== null && typeof v === "object" && !Array.isArray(v) ? v as Record<string, unknown> : null;
}

/** The one refund id an order can have: 3 to 40 letters and digits (our order ids are uuids, which makes 38). */
function refundIdFor(orderId: string): string {
  if (!ORDER_ID_RE.test(orderId)) throw new RangeError("bad order id");
  const id = `refund${orderId.replace(/[^A-Za-z0-9]/g, "")}`;
  if (id.length > 40) throw new RangeError("order id too long for a refund id");
  return id;
}

/** Cashfree answers with the refund, or (its own example) with a list of one refund. */
function refundState(answer: unknown): RefundState {
  const s = asRecord(Array.isArray(answer) ? answer[0] : answer)?.refund_status;
  if (typeof s !== "string") throw new GatewayRequestError("refund: no refund_status");
  if (s === "SUCCESS") return "done";
  if (s === "CANCELLED" || s === "REJECTED" || s === "FAILED") return "cancelled";
  return "pending"; // PENDING, PENDING_APPROVAL, ONHOLD (goes on after a top-up of our balance) and anything new
}

export class CashfreeGateway implements GatewayAdapter {
  readonly name = "cashfree";
  private readonly fetchFn: typeof fetch;
  private readonly now: () => number;

  constructor(private readonly cfg: CashfreeConfig) {
    this.fetchFn = cfg.fetch ?? ((i, init) => fetch(i, init));
    this.now = cfg.now ?? Date.now;
  }

  private get base(): string {
    return CASHFREE_HOSTS[this.cfg.environment];
  }

  private headers(): Record<string, string> {
    return {
      "content-type": "application/json",
      "x-api-version": CASHFREE_API_VERSION,
      "x-client-id": this.cfg.appId,
      "x-client-secret": this.cfg.secretKey,
    };
  }

  /** `orderId` set: a 404 means Cashfree does not know that order (GatewayOrderNotFoundError). */
  private async call(method: "GET" | "POST", path: string, body?: unknown, orderId?: string): Promise<unknown> {
    const res = await this.fetchFn(`${this.base}${path}`, {
      method,
      headers: this.headers(),
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    if (res.status === 404 && orderId !== undefined) {
      await res.body?.cancel();
      throw new GatewayOrderNotFoundError(orderId);
    }
    if (!res.ok) {
      await res.body?.cancel(); // never log or surface the body: it may echo request data
      throw new GatewayRequestError(`cashfree ${method} ${path.split("/").slice(0, 2).join("/")} failed`, res.status);
    }
    try {
      return await res.json();
    } catch {
      throw new GatewayRequestError("cashfree returned a non-JSON body", res.status);
    }
  }

  /** Our reference is the Cashfree order_id. */
  orderIdFor(ref: string): string {
    return ref;
  }

  /** `ref` becomes the Cashfree order_id (<= 45 chars, letters, digits, _ and -). */
  async createOrder(ref: string, amount: number, customer: GatewayCustomer): Promise<GatewayOrder> {
    if (!ORDER_ID_RE.test(ref)) throw new RangeError("bad order reference");
    if (!Number.isFinite(amount) || amount <= 0) throw new RangeError("amount must be positive");
    const details: Record<string, string> = { customer_id: customer.id, customer_phone: customer.phone };
    if (customer.email) details.customer_email = customer.email;
    const r = asRecord(
      await this.call("POST", "/orders", {
        order_id: ref,
        order_amount: amount,
        order_currency: "INR",
        customer_details: details,
        order_meta: { notify_url: this.cfg.notifyUrl },
        order_expiry_time: new Date(this.now() + ORDER_EXPIRY_MS).toISOString(),
      }),
    );
    const sessionId = r?.payment_session_id;
    if (typeof sessionId !== "string" || sessionId === "") throw new GatewayRequestError("create order: no payment_session_id");
    const orderId = typeof r?.order_id === "string" ? r.order_id : ref;
    return {
      gateway: this.name,
      orderId,
      checkout: {
        type: "cashfree",
        payment_session_id: sessionId,
        order_id: orderId,
        environment: this.cfg.environment,
      },
    };
  }

  async verifyWebhook(rawBody: Uint8Array, headers: Headers): Promise<boolean> {
    if (!this.cfg.secretKey) return false;
    const signature = headers.get("x-webhook-signature")?.trim() ?? "";
    const timestamp = headers.get("x-webhook-timestamp")?.trim() ?? "";
    if (!/^\d{10,16}$/.test(timestamp)) return false;
    const payload = new Uint8Array(new TextEncoder().encode(timestamp).length + rawBody.length);
    payload.set(new TextEncoder().encode(timestamp), 0);
    payload.set(rawBody, payload.length - rawBody.length);
    const expected = await hmacSha256Base64(this.cfg.secretKey, payload);
    const same = timingSafeEqual(signature, expected); // always compared, before the age check
    const fresh = Math.abs(this.now() - Number(timestamp)) <= WEBHOOK_MAX_AGE_MS;
    return same && fresh;
  }

  parseWebhook(body: unknown): ParsedWebhook {
    const b = asRecord(body);
    if (!b) throw new GatewayPayloadError("body must be an object");
    if (typeof b.type !== "string") throw new GatewayPayloadError("type missing");
    if (b.type !== "PAYMENT_SUCCESS_WEBHOOK") return { event: "ignored" };
    const data = asRecord(b.data);
    const order = asRecord(data?.order);
    const payment = asRecord(data?.payment);
    if (!order || !payment) throw new GatewayPayloadError("data missing");
    if (payment.payment_status !== "SUCCESS") return { event: "ignored" };
    if (typeof order.order_id !== "string" || !ORDER_ID_RE.test(order.order_id)) throw new GatewayPayloadError("bad order_id");
    const pid = typeof payment.cf_payment_id === "number" && Number.isSafeInteger(payment.cf_payment_id) ? String(payment.cf_payment_id) : payment.cf_payment_id;
    if (typeof pid !== "string" || !PAYMENT_ID_RE.test(pid)) throw new GatewayPayloadError("bad cf_payment_id");
    // order_amount is what we created the order for; payment_amount may include surcharges.
    const amount = order.order_amount;
    if (order.order_currency !== "INR" || typeof amount !== "number" || !Number.isFinite(amount) || amount <= 0) {
      return {
        event: "invalid",
        orderId: order.order_id,
        paymentId: pid,
        amount: typeof amount === "number" && Number.isFinite(amount) ? amount : null,
        currency: typeof order.order_currency === "string" ? order.order_currency : null,
      };
    }
    return {
      event: "payment.captured",
      orderId: order.order_id,
      paymentId: pid,
      amount,
      method: methodFromPaymentGroup(payment.payment_group),
    };
  }

  /** GET /orders/{id} (404 -> GatewayOrderNotFoundError); the order must be in INR. */
  private async getOrder(orderId: string): Promise<Record<string, unknown>> {
    if (!ORDER_ID_RE.test(orderId)) throw new RangeError("bad order id");
    const o = asRecord(await this.call("GET", `/orders/${encodeURIComponent(orderId)}`, undefined, orderId));
    if (!o || typeof o.order_amount !== "number" || !Number.isFinite(o.order_amount)) {
      throw new GatewayRequestError("get order: bad order_amount");
    }
    if (o.order_currency !== "INR") throw new GatewayRequestError("get order: not INR"); // missing counts as not INR
    return o;
  }

  /**
   * Server-side status check. Throws GatewayOrderNotFoundError on 404 (the order was never created
   * at Cashfree; callers may POST it again with the same order_id). PAID without a successful
   * payment in /payments has no paymentId: callers must not credit it.
   */
  async fetchOrder(orderId: string): Promise<GatewayOrderStatus> {
    const o = await this.getOrder(orderId);
    const amount = o.order_amount as number;
    const s = o.order_status;
    if (s === "PAID") {
      // A 404 here is a request error, not "order not found": the order itself exists.
      const list = await this.call("GET", `/orders/${encodeURIComponent(orderId)}/payments`);
      const ok = Array.isArray(list) ? list.map(asRecord).find((p) => p?.payment_status === "SUCCESS") : undefined;
      const pid = ok?.cf_payment_id;
      return {
        status: "PAID",
        amount,
        paymentId: typeof pid === "number" ? String(pid) : typeof pid === "string" && pid !== "" ? pid : undefined,
        method: ok ? methodFromPaymentGroup(ok.payment_group) : undefined,
      };
    }
    if (s === "ACTIVE") return { status: "ACTIVE", amount };
    if (s === "EXPIRED") return { status: "EXPIRED", amount };
    // TERMINATED, TERMINATION_REQUESTED and anything unknown can no longer be paid.
    return { status: "TERMINATED", amount };
  }

  /**
   * An order opened earlier: ACTIVE for the same amount -> its payment_session_id; unknown at Cashfree
   * (creation failed) -> POST /orders again with the same order_id (a 409 "already exists" from a racing
   * request reads the order again), or {state: "missing"} with createIfMissing: false; PAID -> paid;
   * anything else -> closed.
   */
  async resumeOrder(orderId: string, amount: number, customer: GatewayCustomer, opts: ResumeOptions = {}): Promise<ResumedOrder> {
    let o: Record<string, unknown>;
    try {
      o = await this.getOrder(orderId);
    } catch (e) {
      if (!(e instanceof GatewayOrderNotFoundError)) throw e;
      if (opts.createIfMissing === false) return { state: "missing" };
      try {
        return { state: "open", order: await this.createOrder(orderId, amount, customer) };
      } catch (c) {
        // Another request created it in between ("order already exists"): read that one instead.
        if (!(c instanceof GatewayRequestError && c.status === 409)) throw c;
        o = await this.getOrder(orderId);
      }
    }
    if (o.order_status === "PAID") return { state: "paid" };
    if (o.order_status !== "ACTIVE" || o.order_amount !== amount) return { state: "closed" };
    const sessionId = o.payment_session_id;
    if (typeof sessionId !== "string" || sessionId === "") throw new GatewayRequestError("get order: no payment_session_id");
    return {
      state: "open",
      order: {
        gateway: this.name,
        orderId,
        checkout: { type: "cashfree", payment_session_id: sessionId, order_id: orderId, environment: this.cfg.environment },
      },
    };
  }

  /**
   * POST /orders/{id}/refunds for the whole amount. Cashfree refuses a refund id it already has (409) and more than
   * was paid, so a refusal can mean that our refund was made before and its answer got lost: then that one counts.
   */
  async refundOrder(orderId: string, amount: number): Promise<RefundState> {
    const refundId = refundIdFor(orderId);
    if (!Number.isSafeInteger(amount) || amount <= 0) throw new RangeError("amount must be a positive integer");
    try {
      return refundState(
        await this.call("POST", `/orders/${encodeURIComponent(orderId)}/refunds`, {
          refund_amount: amount,
          refund_id: refundId,
          refund_note: "Extra payment returned",
          refund_speed: "STANDARD",
        }),
      );
    } catch (e) {
      if (!(e instanceof GatewayRequestError && e.refused)) throw e;
      try {
        return await this.fetchRefund(orderId);
      } catch (f) {
        throw f instanceof GatewayRequestError && f.refused ? e : f; // there is no such refund: the refusal stands
      }
    }
  }

  async fetchRefund(orderId: string): Promise<RefundState> {
    const refundId = refundIdFor(orderId);
    return refundState(await this.call("GET", `/orders/${encodeURIComponent(orderId)}/refunds/${refundId}`));
  }
}
