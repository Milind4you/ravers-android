// Payment gateway adapter (wallet-plan section 10 decision 1). Only the dummy gateway exists; a
// real adapter (Razorpay, Cashfree, ...) implements the same interface later.
//
// Env: GATEWAY_MODE must be "dummy" (anything else disables top-ups: 503), and
// GATEWAY_WEBHOOK_SECRET is the HMAC-SHA256 key for gateway-webhook signatures.

import type { Env } from "./http.ts";
import { bytesToHex } from "./qr.ts";

export interface GatewayOrder {
  /** Gateway name stored in wallet.topups.gateway. */
  gateway: string;
  /** Unique gateway order id (wallet.topups.gateway_order_id). */
  orderId: string;
  /** What the app needs to run checkout. */
  checkout: { type: string; order_id: string };
}

export interface WebhookPayment {
  event: "payment.captured";
  orderId: string;
  paymentId: string;
  amount: number;
}

/** `ignored` covers well-formed events this integration does not act on (e.g. payment.failed). */
export type ParsedWebhook = WebhookPayment | { event: "ignored" };

export interface GatewayAdapter {
  readonly name: string;
  /**
   * Creates a gateway order for `amount` tokens. `topupId` is our merchant reference (receipt): a
   * fresh uuid generated before the wallet.topups row exists, because create_topup needs the
   * gateway order id up front.
   */
  createOrder(topupId: string, amount: number): Promise<GatewayOrder>;
  /** True iff the raw body carries a valid gateway signature. */
  verifyWebhook(rawBody: Uint8Array, headers: Headers): Promise<boolean>;
  /** Validates a parsed webhook body. Throws GatewayPayloadError when malformed. */
  parseWebhook(body: unknown): ParsedWebhook;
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

  createOrder(topupId: string, amount: number): Promise<GatewayOrder> {
    if (!Number.isSafeInteger(amount) || amount <= 0) throw new RangeError("amount must be a positive integer");
    const orderId = `dummy_order_${topupId}`;
    return Promise.resolve({ gateway: this.name, orderId, checkout: { type: "dummy", order_id: orderId } });
  }

  async verifyWebhook(rawBody: Uint8Array, headers: Headers): Promise<boolean> {
    if (!this.webhookSecret) return false; // never accept unsigned webhooks
    const given = headers.get(WEBHOOK_SIGNATURE_HEADER)?.trim().toLowerCase() ?? "";
    const expected = await hmacSha256Hex(this.webhookSecret, rawBody);
    // Compare even when the header is malformed, so timing reveals nothing about the secret.
    const same = timingSafeEqual(given, expected);
    return same && /^[0-9a-f]{64}$/.test(given);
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
    return { event: "payment.captured", orderId: b.order_id, paymentId: b.payment_id, amount: b.amount };
  }
}

/** The configured gateway, or null when GATEWAY_MODE is not "dummy" (routes answer 503). */
export function gatewayFromEnv(env: Env): GatewayAdapter | null {
  if (env.GATEWAY_MODE !== "dummy") return null;
  return new DummyGateway(env.GATEWAY_WEBHOOK_SECRET);
}
