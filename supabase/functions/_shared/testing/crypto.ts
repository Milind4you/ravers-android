// Test-only key material and signing helpers: real P-256 keys via WebCrypto, real QRs via qr.ts,
// real till request signatures and proof-of-possession signatures.

import { b64encode } from "../auth.ts";
import { encodeQr, type QrFields, signedBytes } from "../qr.ts";
import { tillCanonical } from "../till_sig.ts";

export class TestKey {
  private constructor(private readonly priv: CryptoKey, readonly publicRaw: Uint8Array) {}

  static async generate(): Promise<TestKey> {
    const kp = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, false, ["sign", "verify"]);
    const raw = new Uint8Array(await crypto.subtle.exportKey("raw", kp.publicKey));
    return new TestKey(kp.privateKey, raw);
  }

  get publicB64(): string {
    return b64encode(this.publicRaw);
  }

  /** Raw r||s (64 bytes) over `data`. */
  async sign(data: Uint8Array | string): Promise<Uint8Array> {
    const bytes = typeof data === "string" ? new TextEncoder().encode(data) : data;
    return new Uint8Array(await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, this.priv, new Uint8Array(bytes)));
  }

  async signB64(data: Uint8Array | string): Promise<string> {
    return b64encode(await this.sign(data));
  }

  /** A signed v1 QR string. */
  async qr(f: Omit<QrFields, "v"> & { v?: number }): Promise<string> {
    const fields: QrFields = { v: 1, ...f };
    return encodeQr(fields, await this.sign(signedBytes(fields)));
  }
}

/** Headers for a till-signed request. */
export async function tillHeaders(
  key: TestKey,
  tillId: string,
  method: string,
  path: string,
  body: Uint8Array,
  tsS: number,
): Promise<Record<string, string>> {
  const canonical = await tillCanonical(method, path, tsS, body);
  return { "x-till-id": tillId, "x-till-ts": String(tsS), "x-till-sig": await key.signB64(canonical) };
}
