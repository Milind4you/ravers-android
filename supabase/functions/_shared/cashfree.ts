// Cashfree Payment Gateway adapter (plain fetch, no SDK).
//
// Docs used (checked 22 Nov 2026):
//   API version  x-api-version: 2026-01-01  (latest on the Create Order page)
//   Create Order https://www.cashfree.com/docs/api-reference/payments/latest/orders/create-order
//   Webhooks     https://www.cashfree.com/docs/api-reference/payments/latest/payments/webhooks
//   Signature    https://www.cashfree.com/docs/payments/online/webhooks/signature-verification
//                x-webhook-signature = base64(HMAC-SHA256(x-webhook-timestamp + rawBody, secretKey))

import {
  GatewayPayloadError,
  type GatewayAdapter,
  type GatewayCustomer,
  type GatewayOrder,
  type GatewayOrderStatus,
  type ParsedWebhook,
  type PaymentMethod,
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

  private async call(method: "GET" | "POST", path: string, body?: unknown): Promise<unknown> {
    const res = await this.fetchFn(`${this.base}${path}`, {
      method,
      headers: this.headers(),
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    if (res.status === 404) {
      await res.body?.cancel();
      throw new GatewayOrderNotFoundError(path);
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
    if (typeof amount !== "number" || !Number.isFinite(amount) || amount <= 0) throw new GatewayPayloadError("bad order_amount");
    return {
      event: "payment.captured",
      orderId: order.order_id,
      paymentId: pid,
      amount,
      method: methodFromPaymentGroup(payment.payment_group),
    };
  }

  /**
   * Server-side status check. Throws GatewayOrderNotFoundError on 404 (the order was never created
   * at Cashfree; callers may POST it again with the same order_id).
   */
  async fetchOrder(orderId: string): Promise<GatewayOrderStatus> {
    if (!ORDER_ID_RE.test(orderId)) throw new RangeError("bad order id");
    const enc = encodeURIComponent(orderId);
    const o = asRecord(await this.call("GET", `/orders/${enc}`));
    const amount = o?.order_amount;
    if (typeof amount !== "number" || !Number.isFinite(amount)) throw new GatewayRequestError("get order: bad order_amount");
    const s = o?.order_status;
    if (s === "PAID") {
      const list = await this.call("GET", `/orders/${enc}/payments`);
      const ok = Array.isArray(list) ? list.map(asRecord).find((p) => p?.payment_status === "SUCCESS") : undefined;
      const pid = ok?.cf_payment_id;
      return {
        status: "PAID",
        amount,
        paymentId: typeof pid === "number" ? String(pid) : typeof pid === "string" ? pid : undefined,
        method: ok ? methodFromPaymentGroup(ok.payment_group) : undefined,
      };
    }
    if (s === "ACTIVE") return { status: "ACTIVE", amount };
    if (s === "EXPIRED") return { status: "EXPIRED", amount };
    // TERMINATED, TERMINATION_REQUESTED and anything unknown can no longer be paid.
    return { status: "TERMINATED", amount };
  }
}
