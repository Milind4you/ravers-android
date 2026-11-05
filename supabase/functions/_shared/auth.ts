// Caller authentication: Supabase user JWT, the wallet feature flag, base64 helpers and
// proof-of-possession signatures for key / till registration.

import { HttpError } from "./errors.ts";
import { type Auth, type AuthUser, type Deps, isIntInRange } from "./http.ts";
import { isValidP256PublicKey, verifyQrSignature } from "./qr.ts";

/** Allowed clock difference for proof-of-possession and till-signature timestamps. */
export const SIG_WINDOW_S = 300;

// ---------------------------------------------------------------------------------------------
// Base64 (standard alphabet, padded), strict.

const B64_RE = /^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/;

export function b64decode(s: unknown): Uint8Array | null {
  if (typeof s !== "string" || s.length === 0 || s.length > 4096 || !B64_RE.test(s)) return null;
  try {
    const bin = atob(s);
    const out = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  } catch {
    return null;
  }
}

export function b64encode(b: Uint8Array): string {
  let bin = "";
  for (let i = 0; i < b.length; i++) bin += String.fromCharCode(b[i]);
  return btoa(bin);
}

// ---------------------------------------------------------------------------------------------
// User JWT

export function bearerToken(req: Request): string | null {
  const h = req.headers.get("authorization");
  if (!h) return null;
  const m = /^Bearer\s+(\S+)\s*$/i.exec(h);
  return m ? m[1] : null;
}

/** 401 UNAUTHENTICATED unless the request carries a valid user JWT. */
export async function requireUser(req: Request, deps: Deps): Promise<AuthUser> {
  const token = bearerToken(req);
  if (!token) throw new HttpError("UNAUTHENTICATED");
  const user = await deps.auth.userFromJwt(token);
  if (!user || typeof user.id !== "string" || !/^[0-9a-f-]{36}$/i.test(user.id)) {
    throw new HttpError("UNAUTHENTICATED");
  }
  return { id: user.id.toLowerCase() };
}

/** 403 WALLET_DISABLED unless flags_for(user).wallet_enabled (global flag OR beta list). */
export async function requireWalletEnabled(deps: Deps, userId: string): Promise<Record<string, unknown>> {
  const flags = await deps.db.rpc("flags_for", { p_user: userId });
  if (flags === null || typeof flags !== "object" || typeof (flags as { wallet_enabled?: unknown }).wallet_enabled !== "boolean") {
    throw new Error("flags_for returned an unexpected shape");
  }
  if ((flags as { wallet_enabled: boolean }).wallet_enabled !== true) throw new HttpError("WALLET_DISABLED");
  return flags as Record<string, unknown>;
}

/** Minimal structural view of supabase-js auth used by the production Auth. */
export interface GetUserClient {
  auth: {
    getUser(jwt: string): PromiseLike<{
      data: { user: { id: string; email_confirmed_at?: string | null; is_anonymous?: boolean | null } | null };
      error: unknown;
    }>;
  };
}

/** Production Auth: supabase.auth.getUser(jwt); requires a confirmed e-mail and a non-anonymous user. */
export function supabaseAuth(client: GetUserClient): Auth {
  return {
    async userFromJwt(token) {
      const { data, error } = await client.auth.getUser(token);
      const u = data?.user;
      if (error || !u) return null;
      if (!u.email_confirmed_at || u.is_anonymous === true) return null;
      return { id: u.id };
    },
  };
}

// ---------------------------------------------------------------------------------------------
// Proof of possession (POST /wallet/keys, POST /tills/register)

/** Decodes and validates a client public key: base64 of a 65-byte on-curve P-256 point, else 400. */
export function requirePublicKey(x: unknown): Uint8Array {
  const raw = b64decode(x);
  if (!raw || !isValidP256PublicKey(raw)) throw new HttpError("BAD_REQUEST", "Invalid public key");
  return raw;
}

/**
 * Verifies a pop signature (raw r||s, base64) over UTF-8 `message` made with `publicKey`, and that
 * `ts` (unix seconds) is within +-300 s of now. Failures are 400 BAD_REQUEST.
 */
export async function requirePop(
  publicKey: Uint8Array,
  message: string,
  ts: unknown,
  popSig: unknown,
  nowMs: number,
): Promise<void> {
  if (!isIntInRange(ts, 0, Number.MAX_SAFE_INTEGER)) throw new HttpError("BAD_REQUEST", "Invalid ts");
  if (Math.abs(Math.floor(nowMs / 1000) - ts) > SIG_WINDOW_S) {
    throw new HttpError("BAD_REQUEST", "Proof of possession expired; sync the clock and retry");
  }
  const sig = b64decode(popSig);
  if (!sig || sig.length !== 64) throw new HttpError("BAD_REQUEST", "Invalid pop_sig");
  if (!(await verifyQrSignature(publicKey, new TextEncoder().encode(message), sig))) {
    throw new HttpError("BAD_REQUEST", "Invalid pop_sig");
  }
}
