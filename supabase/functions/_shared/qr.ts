// QR payload v1 codec (docs/wallet/CONTRACT.md section 1). Shared by Edge Functions.
//
//   qr     = "RVR1:" + Base45(CBOR([v, eid, wid, kid, ctr, amt, ts, sig]))
//   signed = CBOR([v, eid, wid, kid, ctr, amt, ts])     (the exact signed bytes)
//
// Base45 per RFC 9285; canonical CBOR subset (uint / bstr / array, shortest form); signatures are
// ECDSA P-256 / SHA-256 in raw r||s form. Never log full QR strings.
//
// INVARIANT (signature malleability): ECDSA signatures are malleable. (r, s) and (r, n - s) both
// verify, and low-S is deliberately NOT required on either platform (wallet-plan.md). Anyone who
// has seen a QR can therefore produce a DIFFERENT QR string for the SAME signed payload. Base45 and
// the canonical CBOR are otherwise bijective, so this is the only way to get a second string.
// Consequences:
//   - Never use the QR string, the sig bytes, or any hash of them as a dedupe, replay, cache or
//     idempotency key. That includes the till app's offline and recent-scan caches.
//   - Always key on the signed fields, i.e. (kid, ctr). payments UNIQUE(kid, ctr) and the
//     (till_id, order_id) replay rule already do this.
//
// Public keys from clients (POST /wallet/keys, POST /tills/register) must be checked with
// isValidP256PublicKey() before they are stored. WebCrypto importKey("raw") does NOT check that
// the point is on the curve.

export class QrFormatError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "QrFormatError";
  }
}

export type CborItem = number | Uint8Array | CborItem[];

export interface QrFields {
  v: number;
  eid: number;
  wid: string; // lowercase uuid
  kid: number;
  ctr: number;
  amt: number;
  ts: number;
}

export interface DecodedQr extends QrFields {
  sig: Uint8Array;
  signed: Uint8Array;
}

export const QR_PREFIX = "RVR1:";
export const QR_VERSION = 1;
export const MAX_QR_LENGTH = 512; // longest well-formed v1 QR is 200 characters
export const CBOR_MAX_DEPTH = 8;
const WID_SIZE = 16;
const SIG_SIZE = 64;

// ---------------------------------------------------------------------------------------------
// Base45 (RFC 9285)

const B45 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";
const B45_DECODE: Int16Array = (() => {
  const t = new Int16Array(128).fill(-1);
  for (let i = 0; i < B45.length; i++) t[B45.charCodeAt(i)] = i;
  return t;
})();

export function base45Encode(b: Uint8Array): string {
  let s = "";
  let i = 0;
  for (; i + 1 < b.length; i += 2) {
    const n = (b[i] << 8) | b[i + 1];
    s += B45[n % 45] + B45[Math.floor(n / 45) % 45] + B45[Math.floor(n / 2025)];
  }
  if (i < b.length) {
    const n = b[i];
    s += B45[n % 45] + B45[Math.floor(n / 45)];
  }
  return s;
}

function b45Value(s: string, i: number): number {
  const c = s.charCodeAt(i);
  const v = c < 128 ? B45_DECODE[c] : -1;
  if (v < 0) throw new QrFormatError("base45: invalid character");
  return v;
}

export function base45Decode(s: string): Uint8Array {
  if (typeof s !== "string") throw new QrFormatError("base45: not a string");
  const len = s.length;
  if (len % 3 === 1) throw new QrFormatError("base45: invalid length");
  const out = new Uint8Array(Math.floor(len / 3) * 2 + (len % 3 === 2 ? 1 : 0));
  let o = 0;
  let i = 0;
  for (; i + 2 < len; i += 3) {
    const n = b45Value(s, i) + b45Value(s, i + 1) * 45 + b45Value(s, i + 2) * 2025;
    if (n > 0xffff) throw new QrFormatError("base45: group value out of range");
    out[o++] = n >> 8;
    out[o++] = n & 0xff;
  }
  if (i < len) {
    const n = b45Value(s, i) + b45Value(s, i + 1) * 45;
    if (n > 0xff) throw new QrFormatError("base45: group value out of range");
    out[o] = n;
  }
  return out;
}

// ---------------------------------------------------------------------------------------------
// Canonical CBOR subset: major 0 (uint), 2 (bstr), 4 (array)

const TWO_32 = 0x1_0000_0000;

function cborHead(out: number[], major: number, v: number): void {
  if (!Number.isSafeInteger(v) || v < 0) throw new RangeError("cbor: value out of range");
  const mt = major << 5;
  if (v < 24) {
    out.push(mt | v);
  } else if (v <= 0xff) {
    out.push(mt | 24, v);
  } else if (v <= 0xffff) {
    out.push(mt | 25, v >>> 8, v & 0xff);
  } else if (v <= 0xffff_ffff) {
    out.push(mt | 26, (v >>> 24) & 0xff, (v >>> 16) & 0xff, (v >>> 8) & 0xff, v & 0xff);
  } else {
    const hi = Math.floor(v / TWO_32);
    const lo = v % TWO_32;
    out.push(mt | 27);
    for (const w of [hi, lo]) out.push((w >>> 24) & 0xff, (w >>> 16) & 0xff, (w >>> 8) & 0xff, w & 0xff);
  }
}

function cborWrite(out: number[], item: CborItem, depth: number): void {
  if (depth > CBOR_MAX_DEPTH) throw new RangeError("cbor: nesting too deep");
  if (typeof item === "number") {
    cborHead(out, 0, item);
  } else if (item instanceof Uint8Array) {
    cborHead(out, 2, item.length);
    for (let i = 0; i < item.length; i++) out.push(item[i]);
  } else if (Array.isArray(item)) {
    cborHead(out, 4, item.length);
    for (const x of item) cborWrite(out, x, depth + 1);
  } else {
    throw new TypeError("cbor: unsupported item");
  }
}

/** Shortest-form encoding. Throws RangeError/TypeError for values outside the subset. */
export function cborEncode(item: CborItem): Uint8Array {
  const out: number[] = [];
  cborWrite(out, item, 0);
  return Uint8Array.from(out);
}

/** Strict decoding; throws QrFormatError on anything non-canonical or outside the subset. */
export function cborDecode(b: Uint8Array): CborItem {
  let pos = 0;

  const byte = (): number => {
    if (pos >= b.length) throw new QrFormatError("cbor: truncated");
    return b[pos++];
  };
  const readBe = (n: number): number => {
    let v = 0;
    for (let i = 0; i < n; i++) v = v * 256 + byte(); // n <= 4 here, stays exact
    return v;
  };
  const argument = (info: number): number => {
    if (info < 24) return info;
    let v: number;
    let min: number;
    switch (info) {
      case 24:
        v = readBe(1);
        min = 24;
        break;
      case 25:
        v = readBe(2);
        min = 0x100;
        break;
      case 26:
        v = readBe(4);
        min = 0x1_0000;
        break;
      case 27: {
        const hi = readBe(4);
        const lo = readBe(4);
        if (hi > 0x1f_ffff) throw new QrFormatError("cbor: integer above 2^53-1");
        v = hi * TWO_32 + lo;
        min = TWO_32;
        break;
      }
      case 31:
        throw new QrFormatError("cbor: indefinite length");
      default:
        throw new QrFormatError("cbor: reserved additional info");
    }
    if (v > Number.MAX_SAFE_INTEGER) throw new QrFormatError("cbor: integer above 2^53-1");
    if (v < min) throw new QrFormatError("cbor: non-shortest encoding");
    return v;
  };
  const item = (depth: number): CborItem => {
    if (depth > CBOR_MAX_DEPTH) throw new QrFormatError("cbor: nesting too deep");
    const initial = byte();
    const major = initial >> 5;
    const info = initial & 0x1f;
    if (major !== 0 && major !== 2 && major !== 4) throw new QrFormatError("cbor: unsupported major type");
    const arg = argument(info);
    if (major === 0) return arg;
    // A bstr needs `arg` bytes and an array at least one byte per item.
    if (arg > b.length - pos) throw new QrFormatError("cbor: truncated");
    if (major === 2) {
      const v = b.slice(pos, pos + arg);
      pos += arg;
      return v;
    }
    const items: CborItem[] = [];
    for (let i = 0; i < arg; i++) items.push(item(depth + 1));
    return items;
  };

  const root = item(0);
  if (pos !== b.length) throw new QrFormatError("cbor: trailing bytes");
  return root;
}

// ---------------------------------------------------------------------------------------------
// Helpers

const UUID_RE = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;

export function uuidToBytes(uuid: string): Uint8Array {
  if (typeof uuid !== "string" || !UUID_RE.test(uuid)) throw new RangeError("qr: invalid uuid");
  return hexToBytes(uuid.replaceAll("-", ""));
}

export function bytesToUuid(b: Uint8Array): string {
  if (b.length !== 16) throw new RangeError("qr: uuid must be 16 bytes");
  const h = bytesToHex(b);
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}

export function bytesToHex(b: Uint8Array): string {
  let s = "";
  for (let i = 0; i < b.length; i++) s += b[i].toString(16).padStart(2, "0");
  return s;
}

export function hexToBytes(hex: string): Uint8Array {
  if (hex.length % 2 !== 0 || !/^[0-9a-fA-F]*$/.test(hex)) throw new RangeError("invalid hex");
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16);
  return out;
}

function checkFields(f: QrFields): void {
  for (const k of ["v", "eid", "kid", "ctr", "amt", "ts"] as const) {
    const x = f[k];
    if (!Number.isSafeInteger(x) || x < 0) throw new RangeError(`qr: ${k} out of range`);
  }
  if (f.amt < 1) throw new RangeError("qr: amt must be >= 1");
}

function signedItems(f: QrFields): CborItem[] {
  checkFields(f);
  return [f.v, f.eid, uuidToBytes(f.wid), f.kid, f.ctr, f.amt, f.ts];
}

// ---------------------------------------------------------------------------------------------
// QR payload v1

/** The exact bytes that are signed: CBOR array(7). Throws RangeError on invalid fields. */
export function signedBytes(f: QrFields): Uint8Array {
  return cborEncode(signedItems(f));
}

/** Throws RangeError unless sig is 64 bytes and the fields are valid. */
export function encodeQr(f: QrFields, sig: Uint8Array): string {
  if (!(sig instanceof Uint8Array) || sig.length !== SIG_SIZE) throw new RangeError("qr: signature must be 64 bytes");
  return QR_PREFIX + base45Encode(cborEncode([...signedItems(f), sig.slice()]));
}

function asUint(x: CborItem): number {
  if (typeof x !== "number") throw new QrFormatError("qr: expected uint");
  return x;
}

function asBytes(x: CborItem, size: number): Uint8Array {
  if (!(x instanceof Uint8Array)) throw new QrFormatError("qr: expected bstr");
  if (x.length !== size) throw new QrFormatError("qr: wrong bstr length");
  return x;
}

/** Strictly parses a v1 QR string. Does NOT verify the signature. Throws QrFormatError (BAD_QR). */
export function decodeQr(qr: string): DecodedQr {
  if (typeof qr !== "string") throw new QrFormatError("qr: not a string");
  if (qr.length > MAX_QR_LENGTH) throw new QrFormatError("qr: too long");
  if (!qr.startsWith(QR_PREFIX)) throw new QrFormatError("qr: wrong prefix");
  const root = cborDecode(base45Decode(qr.slice(QR_PREFIX.length)));
  if (!Array.isArray(root)) throw new QrFormatError("qr: root is not an array");
  if (root.length !== 8) throw new QrFormatError("qr: wrong array length");
  const v = asUint(root[0]);
  if (v !== QR_VERSION) throw new QrFormatError("qr: unsupported version");
  const eid = asUint(root[1]);
  const wid = bytesToUuid(asBytes(root[2], WID_SIZE));
  const kid = asUint(root[3]);
  const ctr = asUint(root[4]);
  const amt = asUint(root[5]);
  if (amt === 0) throw new QrFormatError("qr: amt must be >= 1");
  const ts = asUint(root[6]);
  const sig = asBytes(root[7], SIG_SIZE);
  const fields: QrFields = { v, eid, wid, kid, ctr, amt, ts };
  // Decoding is canonical, so re-encoding reproduces the exact signed bytes from the QR.
  return { ...fields, sig, signed: signedBytes(fields) };
}

// ---------------------------------------------------------------------------------------------
// ECDSA P-256

const P256_P = 0xffffffff00000001000000000000000000000000ffffffffffffffffffffffffn;
const P256_B = 0x5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604bn;

function coordOf(b: Uint8Array, off: number): bigint {
  let v = 0n;
  for (let i = off; i < off + 32; i++) v = (v << 8n) | BigInt(b[i]);
  return v;
}

/**
 * True iff `raw` is a 65-byte uncompressed SEC1 P-256 public key: prefix 0x04, x < p, y < p, and
 * y^2 == x^3 - 3x + b (mod p). The point at infinity has no uncompressed encoding, so it is
 * rejected too. Use this before storing a client-supplied key. WebCrypto importKey("raw")
 * accepts off-curve points and only fails later, at verify or export. Mirrors Kotlin
 * EcdsaP256.publicKeyFromRaw.
 */
export function isValidP256PublicKey(raw: Uint8Array): boolean {
  if (!(raw instanceof Uint8Array) || raw.length !== 65 || raw[0] !== 0x04) return false;
  const x = coordOf(raw, 1);
  const y = coordOf(raw, 33);
  if (x >= P256_P || y >= P256_P) return false;
  const rhs = (((x * x) % P256_P) * x - 3n * x + P256_B) % P256_P;
  return (y * y) % P256_P === (rhs + P256_P) % P256_P;
}

/**
 * WebCrypto ECDSA P-256 / SHA-256 verification of a raw r||s signature against a 65-byte
 * uncompressed SEC1 public key. Any malformed input (an invalid or off-curve key, a sig length
 * other than 64) returns false. High-S signatures are accepted (see the malleability invariant at
 * the top of this file).
 */
export async function verifyQrSignature(
  publicKeyRaw: Uint8Array,
  signed: Uint8Array,
  sig: Uint8Array,
): Promise<boolean> {
  if (!(sig instanceof Uint8Array) || sig.length !== SIG_SIZE) return false;
  if (!isValidP256PublicKey(publicKeyRaw)) return false;
  try {
    const key = await crypto.subtle.importKey(
      "raw",
      new Uint8Array(publicKeyRaw),
      { name: "ECDSA", namedCurve: "P-256" },
      false,
      ["verify"],
    );
    return await crypto.subtle.verify(
      { name: "ECDSA", hash: "SHA-256" },
      key,
      new Uint8Array(sig),
      new Uint8Array(signed),
    );
  } catch {
    return false;
  }
}
