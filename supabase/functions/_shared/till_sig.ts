// Till request signatures (CONTRACT section 3, "till").
//
//   x-till-id  : till uuid
//   x-till-ts  : unix seconds, within +-300 s of server time
//   x-till-sig : base64 raw r||s (ECDSA P-256 / SHA-256) over UTF-8
//                `${METHOD}\n${path}\n${ts}\n${hex(sha256(body bytes))}`
//
// `path` is the route path without "/functions/v1/till" and without the query string, e.g.
// "/payments/redeem" or "/tills/payments". The key comes from wallet_svc_till_context, which also
// checks that the till is active and the JWT user is staff for the till's event.

import { b64decode, SIG_WINDOW_S } from "./auth.ts";
import { HttpError } from "./errors.ts";
import { type Deps, expectOk, isUuid } from "./http.ts";
import { bytesToHex, verifyQrSignature } from "./qr.ts";

export interface TillContext {
  till_id: string;
  eid: number;
  vendor_id: string;
  organizer_id: string;
  role: string;
}

export async function sha256Hex(b: Uint8Array): Promise<string> {
  return bytesToHex(new Uint8Array(await crypto.subtle.digest("SHA-256", new Uint8Array(b))));
}

export async function tillCanonical(method: string, path: string, ts: number | string, body: Uint8Array): Promise<string> {
  return `${method.toUpperCase()}\n${path}\n${ts}\n${await sha256Hex(body)}`;
}

function unauth(message: string): HttpError {
  return new HttpError("UNAUTHENTICATED", message);
}

/**
 * Checks the till headers, loads the till via till_context (authorising the staff user) and
 * verifies the signature. Missing/malformed headers, a stale ts or a bad signature are 401;
 * till_context declines map as usual (TILL_NOT_AUTHORISED 403, WRONG_EVENT 409, ...).
 */
export async function verifyTillRequest(
  req: Request,
  path: string,
  body: Uint8Array,
  userId: string,
  deps: Deps,
): Promise<TillContext> {
  const tillId = req.headers.get("x-till-id");
  const tsRaw = req.headers.get("x-till-ts");
  const sigRaw = req.headers.get("x-till-sig");
  if (!tillId || !tsRaw || !sigRaw) throw unauth("Till signature required");
  if (!isUuid(tillId)) throw unauth("Malformed x-till-id");
  if (!/^\d{1,15}$/.test(tsRaw)) throw unauth("Malformed x-till-ts");
  const ts = Number(tsRaw);
  const sig = b64decode(sigRaw);
  if (!sig || sig.length !== 64) throw unauth("Malformed x-till-sig");
  if (Math.abs(Math.floor(deps.now() / 1000) - ts) > SIG_WINDOW_S) throw unauth("Till clock out of sync");

  const ctx = expectOk("till_context", await deps.db.rpc("till_context", { p_till: tillId.toLowerCase(), p_user: userId }));
  const pub = b64decode(ctx.public_key_b64);
  if (!pub) throw new Error("till_context returned an unusable public key");
  const canonical = await tillCanonical(req.method, path, tsRaw, body);
  if (!(await verifyQrSignature(pub, new TextEncoder().encode(canonical), sig))) {
    throw unauth("Bad till signature");
  }
  return {
    till_id: String(ctx.till_id),
    eid: ctx.eid as number,
    vendor_id: String(ctx.vendor_id),
    organizer_id: String(ctx.organizer_id),
    role: String(ctx.role),
  };
}
