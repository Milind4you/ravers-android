// Deterministically generates docs/wallet/qr-vectors.json (QR payload v1 test vectors).
//
//   deno run --allow-read --allow-write supabase/functions/_shared/tools/gen_vectors.ts
//
// All keys here are TEST-ONLY, derived from fixed public seeds. Signatures use RFC 6979
// deterministic ECDSA (P-256 / SHA-256, implemented below with BigInt) so every run produces
// byte-identical output.
//
// Cross-implementation evidence pinned as constants:
//   - JVM_VECTORS: signatures produced on the JVM (SHA256withECDSA DER -> EcdsaP256.derToRaw),
//     including one where the r DER INTEGER and one where the s DER INTEGER is 31 bytes, so derToRaw
//     had to left-pad. They are verified here by WebCrypto (JVM -> WebCrypto).
//   - WEBCRYPTO_VECTORS: signatures produced by Deno WebCrypto crypto.subtle.sign. Kotlin
//     QrVectorsTest verifies them with EcdsaP256.verify (WebCrypto -> JVM), including r and s with a
//     leading zero byte, so rawToDer has to strip it.
// public_key_checks pins valid and invalid SEC1 public keys that Kotlin EcdsaP256.publicKeyFromRaw
// and Deno isValidP256PublicKey must agree on.

import {
  base45Encode,
  bytesToHex,
  cborEncode,
  type CborItem,
  hexToBytes,
  isValidP256PublicKey,
  type QrFields,
  signedBytes,
  encodeQr,
  uuidToBytes,
  verifyQrSignature,
} from "../qr.ts";

// ---------------------------------------------------------------------------------------------
// P-256 arithmetic (test tooling only; not constant-time)

export const P = 0xffffffff00000001000000000000000000000000ffffffffffffffffffffffffn;
export const N = 0xffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551n;
const A = P - 3n;
const B = 0x5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604bn;
type Pt = { x: bigint; y: bigint } | null;
const G: Pt = {
  x: 0x6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296n,
  y: 0x4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5n,
};

const mod = (a: bigint, m: bigint) => ((a % m) + m) % m;

function inv(a: bigint, m: bigint): bigint {
  let [r0, r1] = [mod(a, m), m];
  let [s0, s1] = [1n, 0n];
  while (r1 !== 0n) {
    const q = r0 / r1;
    [r0, r1] = [r1, r0 - q * r1];
    [s0, s1] = [s1, s0 - q * s1];
  }
  if (r0 !== 1n) throw new Error("not invertible");
  return mod(s0, m);
}

function add(p1: Pt, p2: Pt): Pt {
  if (p1 === null) return p2;
  if (p2 === null) return p1;
  let l: bigint;
  if (p1.x === p2.x) {
    if (mod(p1.y + p2.y, P) === 0n) return null;
    l = mod((3n * p1.x * p1.x + A) * inv(2n * p1.y, P), P);
  } else {
    l = mod((p2.y - p1.y) * inv(p2.x - p1.x, P), P);
  }
  const x = mod(l * l - p1.x - p2.x, P);
  return { x, y: mod(l * (p1.x - x) - p1.y, P) };
}

function mul(pt: Pt, k: bigint): Pt {
  let r: Pt = null;
  let q = pt;
  while (k > 0n) {
    if (k & 1n) r = add(r, q);
    q = add(q, q);
    k >>= 1n;
  }
  return r;
}

function onCurve(pt: { x: bigint; y: bigint }): boolean {
  return mod(pt.y * pt.y - (pt.x * pt.x * pt.x + A * pt.x + B), P) === 0n;
}

function big(b: Uint8Array): bigint {
  return b.length === 0 ? 0n : BigInt("0x" + bytesToHex(b));
}

function be(v: bigint, len: number): Uint8Array {
  return hexToBytes(v.toString(16).padStart(len * 2, "0"));
}

function concat(...parts: (Uint8Array | number[])[]): Uint8Array {
  const total = parts.reduce((n, p) => n + p.length, 0);
  const out = new Uint8Array(total);
  let o = 0;
  for (const p of parts) {
    out.set(p, o);
    o += p.length;
  }
  return out;
}

async function sha256(b: Uint8Array): Promise<Uint8Array> {
  return new Uint8Array(await crypto.subtle.digest("SHA-256", new Uint8Array(b)));
}

async function hmac(key: Uint8Array, ...parts: (Uint8Array | number[])[]): Promise<Uint8Array> {
  const k = await crypto.subtle.importKey("raw", new Uint8Array(key), { name: "HMAC", hash: "SHA-256" }, false, [
    "sign",
  ]);
  return new Uint8Array(await crypto.subtle.sign("HMAC", k, new Uint8Array(concat(...parts))));
}

/** RFC 6979 deterministic ECDSA P-256 / SHA-256; returns raw r||s (64 bytes). */
export async function signRfc6979(d: bigint, msg: Uint8Array): Promise<Uint8Array> {
  const h1 = await sha256(msg);
  const e = big(h1); // qlen == hlen == 256, so bits2int(h1) == int(h1)
  const x = be(d, 32);
  const h1o = be(e % N, 32);
  let v: Uint8Array = new Uint8Array(32).fill(1);
  let k: Uint8Array = new Uint8Array(32);
  k = await hmac(k, v, [0], x, h1o);
  v = await hmac(k, v);
  k = await hmac(k, v, [1], x, h1o);
  v = await hmac(k, v);
  for (;;) {
    v = await hmac(k, v);
    const kk = big(v);
    if (kk >= 1n && kk < N) {
      const r = mul(G, kk)!.x % N;
      if (r !== 0n) {
        const s = mod(inv(kk, N) * (e + d * r), N);
        if (s !== 0n) return concat(be(r, 32), be(s, 32));
      }
    }
    k = await hmac(k, v, [0]);
    v = await hmac(k, v);
  }
}

// ---------------------------------------------------------------------------------------------
// Test-only keys

export interface TestKey {
  d: bigint;
  pub: Uint8Array; // 65-byte uncompressed SEC1
  pkcs8: Uint8Array;
}

export function keyFromScalar(d: bigint): TestKey {
  if (d <= 0n || d >= N) throw new Error("bad scalar");
  const q = mul(G, d)!;
  const pub = concat([0x04], be(q.x, 32), be(q.y, 32));
  // PKCS#8 PrivateKeyInfo { v0, ecPublicKey/prime256v1, ECPrivateKey { 1, d, [1] publicKey } }
  const pkcs8 = concat(
    hexToBytes("308187020100301306072a8648ce3d020106082a8648ce3d030107046d306b0201010420"),
    be(d, 32),
    hexToBytes("a144034200"),
    pub,
  );
  return { d, pub, pkcs8 };
}

async function seededKey(seed: string): Promise<TestKey> {
  const h = big(await sha256(new TextEncoder().encode(seed)));
  return keyFromScalar((h % (N - 1n)) + 1n);
}

export function b64(b: Uint8Array): string {
  let s = "";
  for (let i = 0; i < b.length; i++) s += String.fromCharCode(b[i]);
  return btoa(s);
}

// ---------------------------------------------------------------------------------------------
// Self-checks: RFC 6979 A.2.5 known answers, and WebCrypto agreement on keys and signatures

async function selfCheck(): Promise<void> {
  if (!onCurve(G!)) throw new Error("G not on curve");
  const rfc = keyFromScalar(0xc9afa9d845ba75166b5c215767b1d6934e50c3db36e89b127b8a622b120f6721n);
  const expectPub = "0460fed4ba255a9d31c961eb74c6356d68c049b8923b61fa6ce669622e60f29fb6" +
    "7903fe1008b8bc99a41ae9e95628bc64f2f1b20c2d7e9f5177a3c294d4462299";
  if (bytesToHex(rfc.pub) !== expectPub) throw new Error("RFC 6979 public key mismatch");
  const cases: [string, string][] = [
    [
      "sample",
      "efd48b2aacb6a8fd1140dd9cd45e81d69d2c877b56aaf991c34d0ea84eaf3716" +
      "f7cb1c942d657c41d436c7a1b6e29f65f3e900dbb9aff4064dc4ab2f843acda8",
    ],
    [
      "test",
      "f1abb023518351cd71d881567b1ea663ed3efcf6c5132b354f28d3b0b7d38367" +
      "019f4113742a2b14bd25926b49c649155f267e60d3814b4c0cc84250e46f0083",
    ],
  ];
  for (const [msg, sig] of cases) {
    const got = bytesToHex(await signRfc6979(rfc.d, new TextEncoder().encode(msg)));
    if (got !== sig) throw new Error(`RFC 6979 signature mismatch for "${msg}"`);
  }
}

async function checkKeyWithWebCrypto(k: TestKey): Promise<void> {
  const priv = await crypto.subtle.importKey("pkcs8", new Uint8Array(k.pkcs8), {
    name: "ECDSA",
    namedCurve: "P-256",
  }, true, ["sign"]);
  const jwk = await crypto.subtle.exportKey("jwk", priv);
  const fromB64u = (s: string) => Uint8Array.from(atob(s.replaceAll("-", "+").replaceAll("_", "/")), (c) =>
    c.charCodeAt(0));
  const pub = concat([0x04], fromB64u(jwk.x!), fromB64u(jwk.y!));
  if (bytesToHex(pub) !== bytesToHex(k.pub)) throw new Error("WebCrypto disagrees on public key");
}

// ---------------------------------------------------------------------------------------------
// Vectors

export interface ValidVector {
  name: string;
  private_key_pkcs8_b64: string;
  public_key_b64: string;
  fields: QrFields;
  signed_hex: string;
  sig_hex: string;
  qr: string;
}

export interface InvalidVector {
  name: string;
  qr: string;
  error: "BAD_QR" | "BAD_SIGNATURE";
  public_key_b64: string;
}

export interface PublicKeyCase {
  name: string;
  public_key_b64: string;
}

export interface Vectors {
  note: string;
  valid: ValidVector[];
  invalid: InvalidVector[];
  public_key_checks: { valid: PublicKeyCase[]; invalid: PublicKeyCase[] };
}

interface PinnedVector {
  name: string;
  fields: QrFields;
  sig_hex: string;
}

const PINNED_WID = "6f1c2b9e-3d4a-4e5f-8a7b-9c0d1e2f3a4b";
const jvmFields = (ctr: number): QrFields => ({ v: 1, eid: 7, wid: PINNED_WID, kid: 42, ctr, amt: 750, ts: 1762345678 });
const wcFields = (ctr: number): QrFields => ({ v: 1, eid: 8, wid: PINNED_WID, kid: 43, ctr, amt: 1250, ts: 1762345900 });

/**
 * Signed on the JVM by app/src/test/java/com/ravers/app/wallet/JvmVectorPrinter.kt
 * (key "basic" = test key A, SHA256withECDSA, DER -> EcdsaP256.derToRaw). ECDSA on the JVM is
 * randomised, so the signatures are pinned here as constants. The JVM DER is kept in a comment.
 */
export const JVM_VECTORS: PinnedVector[] = [
  {
    name: "jvm_signed_sha256withecdsa",
    fields: jvmFields(1001),
    // DER: both INTEGERs are 33 bytes with a 0x00 sign byte.
    // 3046022100e5bf6e2b317bf73f730b00e762917bd1f4b3bd5eaa3a1c1cce53f7534647fa6c02210080dd7835b97ddb6cbb1165f15de63454f93aa4bb3b297323e05f2f724227a029
    sig_hex: "e5bf6e2b317bf73f730b00e762917bd1f4b3bd5eaa3a1c1cce53f7534647fa6c" +
      "80dd7835b97ddb6cbb1165f15de63454f93aa4bb3b297323e05f2f724227a029",
  },
  {
    name: "jvm_signed_r_short_der",
    fields: jvmFields(1002),
    // DER: r INTEGER is 0x1f (31) bytes, so derToRaw left-pads r with one zero byte.
    // 3043021f3e405cb48b6e6c5ad2bae0125afa1d41e2487b46285f70002800c29de8c5df02203d289966460e59e3982c4c31e4a368feef071eef739f3498b5b3c7679654b161
    sig_hex: "003e405cb48b6e6c5ad2bae0125afa1d41e2487b46285f70002800c29de8c5df" +
      "3d289966460e59e3982c4c31e4a368feef071eef739f3498b5b3c7679654b161",
  },
  {
    name: "jvm_signed_s_short_der",
    fields: jvmFields(1003),
    // DER: s INTEGER is 0x1f (31) bytes, so derToRaw left-pads s with one zero byte.
    // 304302206c12e0a9040d419a01e0ae083ad7afc0a61ea90178f6575ba726687b7b5964cd021f25f7aca49824f2f0eb7eca31541a4d9bf4cc778cc74b6cad5b2ff0b7d3df55
    sig_hex: "6c12e0a9040d419a01e0ae083ad7afc0a61ea90178f6575ba726687b7b5964cd" +
      "0025f7aca49824f2f0eb7eca31541a4d9bf4cc778cc74b6cad5b2ff0b7d3df55",
  },
];

/**
 * Signed by Deno 2.9 WebCrypto crypto.subtle.sign({name:"ECDSA",hash:"SHA-256"}) with key "basic"
 * (test key A). Pinned so the JVM verifies real WebCrypto output, not just this file's BigInt
 * signer. The r/s leading-zero cases were found by searching ctr.
 */
export const WEBCRYPTO_VECTORS: PinnedVector[] = [
  {
    name: "webcrypto_signed",
    fields: wcFields(2001),
    sig_hex: "0e73143673d69ef370efe9923a4fc62d51a077967e6e6e369f31b2e35fad65eb" +
      "25fa99e6cd1b5154e501d1de78cd4de565bd50a259828b3982d48fead92730b7",
  },
  {
    name: "webcrypto_signed_r_leading_zero",
    fields: wcFields(2154),
    sig_hex: "00ad38785d73270be552ff382b8bc3da8dda87e5d1eb3020f93900a69a27696e" +
      "b35ba913a1d0092ad4939aa571fbf2e996dceb311e808b44cc7dcf7a2dc988e2",
  },
  {
    name: "webcrypto_signed_s_leading_zero",
    fields: wcFields(2652),
    sig_hex: "d1730279fb59cd0e5aa7c97123f100cc664f022da8cbcc8e7b36aebfa7a6dfbd" +
      "0018aecf41cd7ba1f686d996885033178e58c55fdbb6831966331603cfb1b8b9",
  },
];

function sqrtModP(a: bigint): bigint {
  // p = 3 mod 4, so a^((p+1)/4) is a square root when one exists.
  let r = 1n;
  let b = mod(a, P);
  let e = (P + 1n) / 4n;
  while (e > 0n) {
    if (e & 1n) r = (r * b) % P;
    b = (b * b) % P;
    e >>= 1n;
  }
  if ((r * r) % P !== mod(a, P)) throw new Error("no square root");
  return r;
}

function publicKeyChecks(keyA: TestKey, keyB: TestKey): Vectors["public_key_checks"] {
  const pt = (x: bigint, y: bigint) => concat([0x04], be(x, 32), be(y, 32));
  const y0 = sqrtModP(B); // (0, y0) and (0, p - y0) are on P-256
  const ax = big(keyA.pub.slice(1, 33));
  const ay = big(keyA.pub.slice(33));
  const valid: PublicKeyCase[] = [
    { name: "test_key_a", public_key_b64: b64(keyA.pub) },
    { name: "test_key_b", public_key_b64: b64(keyB.pub) },
    { name: "x_zero_point", public_key_b64: b64(pt(0n, y0)) },
    { name: "x_zero_point_negated", public_key_b64: b64(pt(0n, P - y0)) },
  ];
  const offCurve = keyA.pub.slice();
  offCurve[64] ^= 1;
  const invalid: PublicKeyCase[] = [
    { name: "off_curve_last_byte_flipped", public_key_b64: b64(offCurve) },
    { name: "zero_point", public_key_b64: b64(pt(0n, 0n)) },
    // (p, y0) satisfies the curve equation mod p but x is not reduced: only the x < p check rejects it.
    { name: "x_equals_p_alias_of_valid_point", public_key_b64: b64(pt(P, y0)) },
    { name: "x_equals_p", public_key_b64: b64(pt(P, ay)) },
    { name: "y_equals_p", public_key_b64: b64(pt(ax, P)) },
    { name: "all_ff_coordinates", public_key_b64: b64(pt((1n << 256n) - 1n, (1n << 256n) - 1n)) },
    { name: "compressed_prefix_02_65_bytes", public_key_b64: b64(concat([0x02], keyA.pub.slice(1))) },
    { name: "prefix_00", public_key_b64: b64(concat([0x00], keyA.pub.slice(1))) },
    { name: "compressed_33_bytes", public_key_b64: b64(concat([0x02 | Number(ay & 1n)], keyA.pub.slice(1, 33))) },
    { name: "sec1_infinity_single_00", public_key_b64: b64(Uint8Array.of(0x00)) },
    { name: "length_64", public_key_b64: b64(keyA.pub.slice(0, 64)) },
    { name: "length_66", public_key_b64: b64(concat(keyA.pub, [0])) },
    { name: "empty", public_key_b64: "" },
  ];
  for (const k of valid) {
    if (!isValidP256PublicKey(Uint8Array.from(atob(k.public_key_b64), (c) => c.charCodeAt(0)))) {
      throw new Error(`public key ${k.name} should be valid`);
    }
  }
  for (const k of invalid) {
    if (isValidP256PublicKey(Uint8Array.from(atob(k.public_key_b64), (c) => c.charCodeAt(0)))) {
      throw new Error(`public key ${k.name} should be invalid`);
    }
  }
  return { valid, invalid };
}

const NOTE = "TEST-ONLY vectors for QR payload v1 (docs/wallet/CONTRACT.md section 1). Every private key in " +
  "this file is a publicly known test key derived from a fixed seed: never use them for anything real. " +
  "Generated by supabase/functions/_shared/tools/gen_vectors.ts (RFC 6979 deterministic signatures); " +
  "the vectors named jvm_signed_* were signed on the JVM and webcrypto_signed_* by Deno WebCrypto. Invalid " +
  "vectors carry the public key to verify against (only relevant for BAD_SIGNATURE cases). public_key_checks " +
  "lists SEC1 public keys that every implementation must accept (valid) or reject (invalid).";

const BASE_WID = "3f9c2d1e-8b7a-4c6d-9e5f-0a1b2c3d4e5f";
const BASE: QrFields = { v: 1, eid: 1, wid: BASE_WID, kid: 1, ctr: 1, amt: 450, ts: 1762329600 };

const PREFIX = "RVR1:";
const qrOfCbor = (b: Uint8Array) => PREFIX + base45Encode(b);
const u = (v: number) => cborEncode(v);
const bs = (b: Uint8Array) => cborEncode(b);

export async function buildVectors(): Promise<Vectors> {
  await selfCheck();
  const keyA = await seededKey("ravers-wallet-qr-test-key-A (TEST ONLY)");
  const keyB = await seededKey("ravers-wallet-qr-test-key-B (TEST ONLY)");
  await checkKeyWithWebCrypto(keyA);
  await checkKeyWithWebCrypto(keyB);

  const valid: ValidVector[] = [];
  const pushValid = async (name: string, key: TestKey, fields: QrFields, sig?: Uint8Array) => {
    const signed = signedBytes(fields);
    const s = sig ?? await signRfc6979(key.d, signed);
    if (!(await verifyQrSignature(key.pub, signed, s))) throw new Error(`vector ${name} does not verify`);
    valid.push({
      name,
      private_key_pkcs8_b64: b64(key.pkcs8),
      public_key_b64: b64(key.pub),
      fields,
      signed_hex: bytesToHex(signed),
      sig_hex: bytesToHex(s),
      qr: encodeQr(fields, s),
    });
  };

  await pushValid("basic", keyA, BASE);
  await pushValid("amt_1", keyA, { ...BASE, ctr: 2, amt: 1 });
  const boundaries: [string, number][] = [
    ["uint_23", 23],
    ["uint_24", 24],
    ["uint_255", 255],
    ["uint_256", 256],
    ["uint_65535", 65535],
    ["uint_65536", 65536],
    ["uint_2pow32_minus_1", 4294967295],
    ["uint_2pow32", 4294967296],
    ["uint_max_safe_int", Number.MAX_SAFE_INTEGER],
  ];
  for (const [name, x] of boundaries) {
    await pushValid(name, keyB, { v: 1, eid: x, wid: BASE_WID, kid: x, ctr: x, amt: x, ts: x });
  }
  // eid 0 = "any event" (universal tokens); a plain signed uint, exactly like every other eid.
  await pushValid("eid_0", keyA, { ...BASE, eid: 0, ctr: 5 });
  await pushValid("uint_0_fields", keyB, { v: 1, eid: 0, wid: BASE_WID, kid: 0, ctr: 0, amt: 1, ts: 0 });
  await pushValid("wid_leading_zero_bytes", keyA, { ...BASE, wid: "00000000-0000-4123-8456-0000000000ab", ctr: 3 });
  await pushValid("wid_all_zero", keyA, { ...BASE, wid: "00000000-0000-0000-0000-000000000000", ctr: 4 });

  // Search counters for signatures whose r (then s) starts with a zero byte.
  let foundR = false;
  let foundS = false;
  for (let ctr = 1000; !(foundR && foundS); ctr++) {
    if (ctr > 5000) throw new Error("no leading-zero signature found");
    const f: QrFields = { ...BASE, eid: 2, kid: 9, ctr, amt: 200 };
    const sig = await signRfc6979(keyA.d, signedBytes(f));
    if (!foundR && sig[0] === 0) {
      foundR = true;
      await pushValid("sig_r_leading_zero_byte", keyA, f, sig);
    } else if (!foundS && sig[32] === 0) {
      foundS = true;
      await pushValid("sig_s_leading_zero_byte", keyA, f, sig);
    }
  }

  for (const pv of [...JVM_VECTORS, ...WEBCRYPTO_VECTORS]) {
    await pushValid(pv.name, keyA, pv.fields, hexToBytes(pv.sig_hex));
  }

  // ---- invalid -------------------------------------------------------------------------------
  const invalid: InvalidVector[] = [];
  const pubA = b64(keyA.pub);
  const bad = (name: string, qr: string, error: "BAD_QR" | "BAD_SIGNATURE" = "BAD_QR") =>
    invalid.push({ name, qr, error, public_key_b64: pubA });

  const baseSig = await signRfc6979(keyA.d, signedBytes(BASE));
  const wid = uuidToBytes(BASE_WID);
  // Canonical element encodings of the base payload, so single elements can be swapped out.
  const el = {
    v: u(1),
    eid: u(BASE.eid),
    wid: bs(wid),
    kid: u(BASE.kid),
    ctr: u(BASE.ctr),
    amt: u(BASE.amt),
    ts: u(BASE.ts),
    sig: bs(baseSig),
  };
  type El = keyof typeof el;
  const order: El[] = ["v", "eid", "wid", "kid", "ctr", "amt", "ts", "sig"];
  const raw = (over: Partial<Record<El, Uint8Array>> = {}, head: number[] = [0x88]) =>
    concat(head, ...order.map((k) => over[k] ?? el[k]));
  const baseCbor = raw();
  const baseBody = base45Encode(baseCbor);
  const signedWith = async (f: QrFields) => {
    const items: CborItem[] = [f.v, f.eid, uuidToBytes(f.wid), f.kid, f.ctr, f.amt, f.ts];
    const sig = await signRfc6979(keyA.d, cborEncode(items));
    return qrOfCbor(cborEncode([...items, sig]));
  };

  // Prefix
  bad("wrong_prefix_rvr2", "RVR2:" + baseBody);
  bad("wrong_prefix_lowercase", "rvr1:" + baseBody);
  bad("missing_prefix", baseBody);
  bad("empty_after_prefix", PREFIX);
  bad("empty_string", "");

  // Base45
  bad("base45_invalid_char_lowercase", PREFIX + baseBody.slice(0, 9) + "a" + baseBody.slice(10));
  bad("base45_invalid_char_hash", PREFIX + baseBody.slice(0, 9) + "#" + baseBody.slice(10));
  bad("base45_triple_overflow", PREFIX + "GGW" + baseBody.slice(3)); // 16 + 16*45 + 32*2025 = 65536
  {
    const odd = base45Encode(concat(baseCbor, [0])); // odd byte count -> ends with a 2-char group
    bad("base45_pair_overflow", PREFIX + odd.slice(0, -2) + "::"); // 44 + 44*45 = 2024 > 255
  }
  {
    let body = baseBody;
    while (body.length % 3 !== 1) body += "0";
    bad("base45_invalid_length", PREFIX + body);
  }

  // CBOR canonical-form violations
  bad("non_canonical_uint_1byte_for_small", qrOfCbor(raw({ eid: Uint8Array.of(0x18, 0x01) })));
  bad("non_canonical_uint_4byte_for_16bit", qrOfCbor(raw({ amt: Uint8Array.of(0x1a, 0x00, 0x00, 0x01, 0xc2) })));
  bad(
    "non_canonical_uint_8byte_for_32bit",
    qrOfCbor(raw({ ts: concat([0x1b, 0, 0, 0, 0], be(BigInt(BASE.ts), 4)) })),
  );
  bad("non_canonical_array_length", qrOfCbor(raw({}, [0x98, 0x08])));
  bad("non_canonical_bstr_length", qrOfCbor(raw({ wid: concat([0x58, 0x10], wid) })));
  bad("indefinite_length_array", qrOfCbor(concat(raw({}, [0x9f]), [0xff])));
  bad("indefinite_length_bstr", qrOfCbor(raw({ wid: concat([0x5f, 0x50], wid, [0xff]) })));
  bad("reserved_additional_info_28", qrOfCbor(raw({ kid: Uint8Array.of(0x1c) })));
  bad("trailing_bytes", qrOfCbor(concat(baseCbor, [0x00])));
  bad("truncated", qrOfCbor(baseCbor.slice(0, baseCbor.length - 1)));
  bad("bstr_length_exceeds_input", qrOfCbor(concat(raw({ sig: Uint8Array.of() }), [0x58, 0x40, 1, 2, 3])));

  // CBOR major types / integer range
  bad("negative_int_major_1", qrOfCbor(raw({ eid: Uint8Array.of(0x20) })));
  bad("text_string_major_3", qrOfCbor(raw({ wid: concat([0x70], wid) })));
  bad("map_major_5", qrOfCbor(Uint8Array.of(0xa0)));
  bad("tag_major_6", qrOfCbor(raw({ wid: concat([0xd8, 0x25], bs(wid)) })));
  bad("float_major_7", qrOfCbor(raw({ amt: Uint8Array.of(0xf9, 0x3c, 0x00) })));
  bad("uint_2pow53_above_max_safe", qrOfCbor(raw({ ts: Uint8Array.of(0x1b, 0x00, 0x20, 0, 0, 0, 0, 0, 0) })));
  bad("uint_2pow64_minus_1", qrOfCbor(raw({ ctr: Uint8Array.of(0x1b, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff) })));

  // Structure
  bad("root_not_array", qrOfCbor(bs(wid)));
  bad("array_7_elements", qrOfCbor(concat([0x87], ...order.slice(0, 7).map((k) => el[k]))));
  bad("array_9_elements", qrOfCbor(concat(raw({}, [0x89]), u(0))));
  bad("nested_array_element", qrOfCbor(raw({ kid: Uint8Array.of(0x81, 0x01) })));
  bad("wid_as_uint", qrOfCbor(raw({ wid: u(5) })));
  bad("sig_as_uint", qrOfCbor(raw({ sig: u(0) })));
  bad("eid_as_bstr", qrOfCbor(raw({ eid: bs(Uint8Array.of(1)) })));
  bad("wid_15_bytes", qrOfCbor(raw({ wid: bs(wid.slice(0, 15)) })));
  bad("wid_17_bytes", qrOfCbor(raw({ wid: bs(concat(wid, [0])) })));
  bad("sig_63_bytes", qrOfCbor(raw({ sig: bs(baseSig.slice(0, 63)) })));
  bad("sig_65_bytes", qrOfCbor(raw({ sig: bs(concat(baseSig, [0])) })));
  bad("sig_empty", qrOfCbor(raw({ sig: bs(new Uint8Array(0)) })));

  // Semantic field rules (otherwise validly signed)
  bad("version_2", await signedWith({ ...BASE, v: 2 }));
  bad("version_0", await signedWith({ ...BASE, v: 0 }));
  {
    // amt = 0 cannot go through signedBytes (which refuses it), so build the items directly.
    const items: CborItem[] = [1, BASE.eid, wid, BASE.kid, BASE.ctr, 0, BASE.ts];
    const sig = await signRfc6979(keyA.d, cborEncode(items));
    bad("amt_0", qrOfCbor(cborEncode([...items, sig])));
  }

  // Signature failures (structurally valid)
  bad("tampered_amount", qrOfCbor(raw({ amt: u(BASE.amt + 1) })), "BAD_SIGNATURE");
  bad("tampered_amount_larger", qrOfCbor(raw({ amt: u(4500) })), "BAD_SIGNATURE");
  bad("tampered_ctr", qrOfCbor(raw({ ctr: u(2) })), "BAD_SIGNATURE");
  bad("tampered_eid", qrOfCbor(raw({ eid: u(2) })), "BAD_SIGNATURE");
  bad("tampered_kid", qrOfCbor(raw({ kid: u(2) })), "BAD_SIGNATURE");
  bad("tampered_ts", qrOfCbor(raw({ ts: u(BASE.ts + 60) })), "BAD_SIGNATURE");
  {
    const w = wid.slice();
    w[15] ^= 1;
    bad("tampered_wid", qrOfCbor(raw({ wid: bs(w) })), "BAD_SIGNATURE");
  }
  {
    const s = baseSig.slice();
    s[40] ^= 0x01;
    bad("sig_bit_flipped", qrOfCbor(raw({ sig: bs(s) })), "BAD_SIGNATURE");
  }
  bad("sig_all_zero", qrOfCbor(raw({ sig: bs(new Uint8Array(64)) })), "BAD_SIGNATURE");
  bad("sig_r_equals_n", qrOfCbor(raw({ sig: bs(concat(be(N, 32), baseSig.slice(32))) })), "BAD_SIGNATURE");
  bad("sig_all_ff", qrOfCbor(raw({ sig: bs(new Uint8Array(64).fill(0xff)) })), "BAD_SIGNATURE");
  bad(
    "signed_by_other_key",
    qrOfCbor(raw({ sig: bs(await signRfc6979(keyB.d, signedBytes(BASE))) })),
    "BAD_SIGNATURE",
  );

  return { note: NOTE, valid, invalid, public_key_checks: publicKeyChecks(keyA, keyB) };
}

export function vectorsJson(v: Vectors): string {
  return JSON.stringify(v, null, 2) + "\n";
}

export const VECTORS_URL = new URL("../../../../docs/wallet/qr-vectors.json", import.meta.url);

if (import.meta.main) {
  const json = vectorsJson(await buildVectors());
  await Deno.writeTextFile(VECTORS_URL, json);
  console.log(`wrote ${VECTORS_URL.pathname}`);
}
