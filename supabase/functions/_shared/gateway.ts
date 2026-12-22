// Payment gateway adapter (wallet-plan section 10 decision 1). The dummy gateway and the Cashfree
// gateway (cashfree.ts) implement the same interface.
//
// Env: GATEWAY_MODE is dummy | cashfree_sandbox | cashfree_production (anything else disables
// payments: 503). Dummy uses GATEWAY_WEBHOOK_SECRET (HMAC-SHA256 key for gateway-webhook
// signatures); Cashfree uses CASHFREE_APP_ID and CASHFREE_SECRET_KEY (the secret also signs
// Cashfree's webhooks) and notifies SUPABASE_URL/functions/v1/gateway-webhook.

import { CashfreeGateway, GatewayOrderNotFoundError } from "./cashfree.ts";
import type { Env } from "./http.ts";
import { bytesToHex } from "./qr.ts";

/** Payment methods the app and ledger know. Cashfree payment groups all map onto these. */
export type PaymentMethod = "upi" | "card" | "netbanking" | "wallet";
export const PAYMENT_METHODS: readonly PaymentMethod[] = ["upi", "card", "netbanking", "wallet"];

export interface GatewayCustomer {
  id: string;
  phone: string;
  email?: string;
}

export interface GatewayOrderStatus {
  status: "PAID" | "ACTIVE" | "EXPIRED" | "TERMINATED";
  paymentId?: string;
  amount: number;
  method?: PaymentMethod;
}

export interface GatewayOrder {
  /** Gateway name stored in wallet.topups.gateway. */
  gateway: string;
  /** Unique gateway order id (wallet.topups.gateway_order_id). */
  orderId: string;
  /** What the app needs to run checkout. */
  checkout:
    | { type: "dummy"; order_id: string }
    | {
      type: "cashfree";
      payment_session_id: string;
      order_id: string;
      environment: "SANDBOX" | "PRODUCTION";
    };
}

export interface WebhookPayment {
  event: "payment.captured";
  orderId: string;
  paymentId: string;
  amount: number;
  method?: PaymentMethod;
}

/**
 * resumeOrder's answer for a gateway order we already opened: still payable (with fresh checkout data),
 * already paid at the gateway, or no longer payable (expired, terminated, or for another amount).
 */
export type ResumedOrder =
  | { state: "open"; order: GatewayOrder }
  | { state: "paid" }
  | { state: "closed" }
  /** Only with createIfMissing: false: the gateway does not know the order. */
  | { state: "missing" };

export interface ResumeOptions {
  /** Default true: an order the gateway does not know is created again with the same order id. */
  createIfMissing?: boolean;
}

/**
 * A correctly signed success event that names our order and payment but cannot be credited: not INR, or an
 * amount that is missing / not positive. Never credited; the webhook alerts it and refuses it (200).
 */
export interface InvalidPayment {
  event: "invalid";
  orderId: string;
  paymentId: string;
  amount: number | null;
  currency: string | null;
}

/** `ignored` covers well-formed events this integration does not act on (e.g. payment.failed). */
export type ParsedWebhook = WebhookPayment | InvalidPayment | { event: "ignored" };

/** Where a refund stands: the money is back, the gateway is still at it, or the gateway stopped it. */
export type RefundState = "done" | "pending" | "cancelled";

export interface GatewayAdapter {
  readonly name: string;
  /**
   * Creates a gateway order for `amount` rupees. `ref` is our merchant reference: a fresh uuid
   * generated before our row exists, because create_topup needs the gateway order id up front.
   */
  createOrder(ref: string, amount: number, customer: GatewayCustomer): Promise<GatewayOrder>;
  /** The gateway order id createOrder(ref, ...) will use, so our row can exist before the gateway call. */
  orderIdFor(ref: string): string;
  /**
   * Checkout data for an order we opened earlier (the session id is not stored). An order the gateway
   * does not know (its creation failed) is created again with the same order id.
   */
  resumeOrder(orderId: string, amount: number, customer: GatewayCustomer, opts?: ResumeOptions): Promise<ResumedOrder>;
  /** True iff the raw body carries a valid gateway signature. */
  verifyWebhook(rawBody: Uint8Array, headers: Headers): Promise<boolean>;
  /** Validates a parsed webhook body. Throws GatewayPayloadError when malformed. */
  parseWebhook(body: unknown): ParsedWebhook;
  /**
   * Server-side order status. Throws GatewayOrderNotFoundError (cashfree.ts) when the gateway does
   * not know the order, so a caller can create it again with the same order id.
   */
  fetchOrder(orderId: string): Promise<GatewayOrderStatus>;
  /**
   * Sends the whole amount of a paid order back to where it came from. An order has one refund, under a fixed id, so
   * asking again never sends money twice: it answers where that one refund stands.
   */
  refundOrder(orderId: string, amount: number): Promise<RefundState>;
  /** Where the refund made by refundOrder stands. */
  fetchRefund(orderId: string): Promise<RefundState>;
}

export class GatewayPayloadError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "GatewayPayloadError";
  }
}

export const WEBHOOK_SIGNATURE_HEADER = "x-gateway-signature";

const ID_RE = /^[A-Za-z0-9_.:-]{1,128}$/;

export async function hmacSha256Hex(secret: string, data: Uint8Array): Promise<string> {
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  return bytesToHex(new Uint8Array(await crypto.subtle.sign("HMAC", key, new Uint8Array(data))));
}

/** Constant-time comparison of two strings (time depends only on the longer length). */
export function timingSafeEqual(a: string, b: string): boolean {
  const ea = new TextEncoder().encode(a);
  const eb = new TextEncoder().encode(b);
  const n = Math.max(ea.length, eb.length);
  let diff = ea.length ^ eb.length;
  for (let i = 0; i < n; i++) diff |= (ea[i] ?? 0) ^ (eb[i] ?? 0);
  return diff === 0;
}

export class DummyGateway implements GatewayAdapter {
  readonly name = "dummy";
  constructor(private readonly webhookSecret: string | undefined) {}

  orderIdFor(ref: string): string {
    return ref.startsWith("dummy_order_") ? ref : `dummy_order_${ref}`;
  }

  createOrder(ref: string, amount: number, _customer?: GatewayCustomer): Promise<GatewayOrder> {
    if (!Number.isSafeInteger(amount) || amount <= 0) throw new RangeError("amount must be a positive integer");
    const orderId = this.orderIdFor(ref);
    return Promise.resolve({ gateway: this.name, orderId, checkout: { type: "dummy", order_id: orderId } });
  }

  /** The dummy gateway keeps no state: an open order is always resumable. */
  resumeOrder(orderId: string, amount: number, customer: GatewayCustomer, _opts?: ResumeOptions): Promise<ResumedOrder> {
    return this.createOrder(orderId, amount, customer).then((order) => ({ state: "open", order }));
  }

  async verifyWebhook(rawBody: Uint8Array, headers: Headers): Promise<boolean> {
    if (!this.webhookSecret) return false; // never accept unsigned webhooks
    const given = headers.get(WEBHOOK_SIGNATURE_HEADER)?.trim().toLowerCase() ?? "";
    const expected = await hmacSha256Hex(this.webhookSecret, rawBody);
    // Compare even when the header is malformed, so timing reveals nothing about the secret.
    const same = timingSafeEqual(given, expected);
    return same && /^[0-9a-f]{64}$/.test(given);
  }

  /** The dummy gateway keeps no orders: completion goes through POST /wallet/topups/:id/complete. */
  fetchOrder(orderId: string): Promise<GatewayOrderStatus> {
    return Promise.reject(new GatewayOrderNotFoundError(orderId));
  }

  refundOrder(_orderId: string, _amount: number): Promise<RefundState> {
    return Promise.reject(new Error("the dummy gateway has no refunds"));
  }

  fetchRefund(_orderId: string): Promise<RefundState> {
    return Promise.reject(new Error("the dummy gateway has no refunds"));
  }

  parseWebhook(body: unknown): ParsedWebhook {
    if (body === null || typeof body !== "object" || Array.isArray(body)) {
      throw new GatewayPayloadError("body must be an object");
    }
    const b = body as Record<string, unknown>;
    if (typeof b.event !== "string") throw new GatewayPayloadError("event missing");
    if (b.event !== "payment.captured") return { event: "ignored" };
    if (typeof b.order_id !== "string" || !ID_RE.test(b.order_id)) throw new GatewayPayloadError("bad order_id");
    if (typeof b.payment_id !== "string" || !ID_RE.test(b.payment_id)) throw new GatewayPayloadError("bad payment_id");
    if (typeof b.amount !== "number" || !Number.isSafeInteger(b.amount) || b.amount <= 0) {
      throw new GatewayPayloadError("bad amount");
    }
    const evt: WebhookPayment = { event: "payment.captured", orderId: b.order_id, paymentId: b.payment_id, amount: b.amount };
    if (b.method !== undefined) {
      if (!PAYMENT_METHODS.includes(b.method as PaymentMethod)) throw new GatewayPayloadError("bad method");
      evt.method = b.method as PaymentMethod;
    }
    return evt;
  }
}

export type GatewayMode = "dummy" | "cashfree_sandbox" | "cashfree_production";

/** GATEWAY_MODE when it yields a usable gateway (gatewayFromEnv), else null (payments unavailable). */
export function gatewayModeFromEnv(env: Env): GatewayMode | null {
  return gatewayFromEnv(env) ? env.GATEWAY_MODE as GatewayMode : null;
}

/** Outbound fetch and clock for the gateway (handlers pass deps.fetch / deps.now; tests mock both). */
export interface GatewayRuntime {
  fetch?: typeof fetch;
  now?: () => number;
}

/** The configured gateway, or null when GATEWAY_MODE or its credentials are missing (routes answer 503). */
export function gatewayFromEnv(env: Env, rt: GatewayRuntime = {}): GatewayAdapter | null {
  const mode = env.GATEWAY_MODE;
  if (mode === "dummy") return new DummyGateway(env.GATEWAY_WEBHOOK_SECRET);
  if (mode === "cashfree_sandbox" || mode === "cashfree_production") {
    const appId = env.CASHFREE_APP_ID;
    const secretKey = env.CASHFREE_SECRET_KEY;
    const base = env.SUPABASE_URL?.replace(/\/+$/, "");
    if (!appId || !secretKey || !base) return null;
    return new CashfreeGateway({
      appId,
      secretKey,
      environment: mode === "cashfree_sandbox" ? "SANDBOX" : "PRODUCTION",
      notifyUrl: `${base}/functions/v1/gateway-webhook`,
      fetch: rt.fetch,
      now: rt.now,
    });
  }
  return null;
}
