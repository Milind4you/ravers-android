// Shared error / decline codes and their HTTP mapping (docs/wallet/CONTRACT.md "Error / decline
// codes" and section 3 "Responses", plus the section 5 amendments).

export const CODES = [
  "BAD_QR",
  "BAD_SIGNATURE",
  "EXPIRED",
  "AMOUNT_MISMATCH",
  "TILL_NOT_AUTHORISED",
  "WRONG_EVENT",
  "WALLET_FROZEN",
  "EVENT_CLOSED",
  "INSUFFICIENT_BALANCE",
  "CODE_USED",
  "ORDER_ALREADY_PAID",
  "RATE_LIMITED",
  "PIN_INVALID",
  "PIN_LOCKED",
  "REVERSAL_NOT_ALLOWED",
  "ALREADY_REVERSED",
  "WALLET_DISABLED",
  "UNAUTHENTICATED",
  "FORBIDDEN",
  "BAD_REQUEST",
  "NOT_FOUND",
  "TOPUP_INVALID",
  "NOT_ADMIN",
  "PARTY_CLOSED",
  "INSUFFICIENT_FUNDS",
  // Cashfree payments (202611220012 / 202611220013)
  "PRICE_MISMATCH",
  "TOKEN_LOADS_OFF",
  "PHONE_REQUIRED",
  "PARTY_UNAVAILABLE",
  "SOLD_OUT",
  "INTERNAL",
] as const;

export type Code = typeof CODES[number];

const CODE_SET: ReadonlySet<string> = new Set(CODES);

export function isCode(x: unknown): x is Code {
  return typeof x === "string" && CODE_SET.has(x);
}

/**
 * HTTP status for a code on every route except POST /payments/redeem, which answers 200 for
 * business declines (see redeemDeclineStatus in till/handler.ts).
 *   400 BAD_REQUEST / BAD_QR / BAD_SIGNATURE, 401 UNAUTHENTICATED,
 *   403 FORBIDDEN / WALLET_DISABLED / TILL_NOT_AUTHORISED / NOT_ADMIN, 404 NOT_FOUND,
 *   409 business conflicts, 429 RATE_LIMITED, 500 INTERNAL.
 */
export function httpStatusFor(code: Code): number {
  switch (code) {
    case "BAD_REQUEST":
    case "BAD_QR":
    case "BAD_SIGNATURE":
      return 400;
    case "UNAUTHENTICATED":
      return 401;
    case "FORBIDDEN":
    case "WALLET_DISABLED":
    case "TILL_NOT_AUTHORISED":
    case "NOT_ADMIN":
      return 403;
    case "NOT_FOUND":
      return 404;
    case "RATE_LIMITED":
      return 429;
    case "INTERNAL":
      return 500;
    default:
      return 409; // business conflicts
  }
}

/** Human-readable messages. Redeem declines use the till UI wording from CONTRACT section 4. */
const MESSAGES: Record<Code, string> = {
  BAD_QR: "Not a valid RAVERS code",
  BAD_SIGNATURE: "Not a valid RAVERS code",
  EXPIRED: "Code expired — ask for a new one",
  AMOUNT_MISMATCH: "Amount doesn't match the order",
  TILL_NOT_AUTHORISED: "This till is not authorised",
  WRONG_EVENT: "Code is for another event",
  WALLET_FROZEN: "Wallet blocked",
  EVENT_CLOSED: "Event closed",
  INSUFFICIENT_BALANCE: "Not enough tokens for this event",
  CODE_USED: "This code was already used",
  ORDER_ALREADY_PAID: "Order already paid",
  RATE_LIMITED: "Too many scans, wait a moment",
  PIN_INVALID: "Wrong supervisor PIN",
  PIN_LOCKED: "Too many wrong PINs, try again in 15 minutes",
  REVERSAL_NOT_ALLOWED: "This payment can't be refunded here",
  ALREADY_REVERSED: "This payment was refunded",
  WALLET_DISABLED: "Wallet is not available",
  UNAUTHENTICATED: "Sign in required",
  FORBIDDEN: "Not allowed",
  BAD_REQUEST: "Bad request",
  NOT_FOUND: "Not found",
  TOPUP_INVALID: "Top-up not valid",
  NOT_ADMIN: "Only RAVERS.IN admins can receive tokens.",
  PARTY_CLOSED: "This party is closed for payments.",
  INSUFFICIENT_FUNDS: "Not enough Rave Tokens",
  PRICE_MISMATCH: "The price has changed. Please check your order again.",
  TOKEN_LOADS_OFF: "Loading Rave Tokens isn't available right now",
  PHONE_REQUIRED: "Add your phone number to pay",
  PARTY_UNAVAILABLE: "This party isn't taking bookings",
  SOLD_OUT: "This pass is sold out",
  INTERNAL: "Something went wrong",
};

export function messageFor(code: Code): string {
  return MESSAGES[code];
}

export const APPROVED_MESSAGE = "Payment approved";
export const REPLAY_MESSAGE = "Already paid ✓";

/** A request-level failure that becomes an `{ok:false, code, message}` JSON response. */
export class HttpError extends Error {
  readonly code: Code;
  readonly status: number;
  readonly headers?: Record<string, string>;
  constructor(code: Code, message?: string, status?: number, headers?: Record<string, string>) {
    super(message ?? messageFor(code));
    this.name = "HttpError";
    this.code = code;
    this.status = status ?? httpStatusFor(code);
    this.headers = headers;
  }
}
