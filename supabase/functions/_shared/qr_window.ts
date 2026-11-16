// QR time window for signature-valid payer QRs (CONTRACT section 6), shared by the till's redeem and the
// wallet function's admin receive. Moved unchanged from till/handler.ts.

import { type Env, log } from "./http.ts";

/**
 * Fallback QR window. The source of truth is wallet.app_config qr_max_age_s / qr_max_future_s,
 * returned by key_for_verify (CONTRACT section 6); env QR_MAX_AGE_S / QR_MAX_FUTURE_S, then these
 * defaults, apply only when the DB does not return a usable value.
 */
export const DEFAULT_QR_MAX_AGE_S = 180;
export const DEFAULT_QR_MAX_FUTURE_S = 60;

function envSeconds(env: Env, key: string, dflt: number): number {
  const v = env[key];
  if (v === undefined || v === "") return dflt;
  if (!/^\d{1,6}$/.test(v)) throw new Error(`${key} must be a non-negative integer number of seconds`);
  return Number(v);
}

/**
 * Largest usable QR window value, in seconds. The same bound applies to the env values (1-6 digits)
 * and in SQL (wallet_private.cfg_int_or_null: ^[0-9]{1,6}$), so a value the DB returns is never
 * silently dropped here.
 */
export const MAX_QR_WINDOW_S = 999_999;

function dbSeconds(fromDb: Record<string, unknown>, key: "qr_max_age_s" | "qr_max_future_s"): number | undefined {
  const v = fromDb[key];
  if (typeof v === "number" && Number.isSafeInteger(v) && v >= 0 && v <= MAX_QR_WINDOW_S) return v;
  // key_for_verify always sends both keys; null means the app_config row is missing or unusable.
  // Either way the env / default fallback is a misconfiguration worth seeing in the logs.
  if (Object.hasOwn(fromDb, key)) {
    log("warn", "qr_window_config_fallback", { key, reason: v === null ? "missing_or_invalid" : "out_of_range" });
  }
  return undefined;
}

/** QR window: app_config values from key_for_verify first, then env, then the defaults. */
export function qrWindow(
  env: Env,
  fromDb: { qr_max_age_s?: unknown; qr_max_future_s?: unknown } = {},
): { maxAge: number; maxFuture: number } {
  const db = fromDb as Record<string, unknown>;
  return {
    maxAge: dbSeconds(db, "qr_max_age_s") ?? envSeconds(env, "QR_MAX_AGE_S", DEFAULT_QR_MAX_AGE_S),
    maxFuture: dbSeconds(db, "qr_max_future_s") ?? envSeconds(env, "QR_MAX_FUTURE_S", DEFAULT_QR_MAX_FUTURE_S),
  };
}
