// deno test --allow-read supabase/functions/_shared/qr_test.ts
import {
  base45Decode,
  base45Encode,
  bytesToHex,
  bytesToUuid,
  cborDecode,
  cborEncode,
  type CborItem,
  CBOR_MAX_DEPTH,
  decodeQr,
  encodeQr,
  hexToBytes,
  isValidP256PublicKey,
  type QrFields,
  QrFormatError,
  signedBytes,
  uuidToBytes,
  verifyQrSignature,
} from "./qr.ts";
import { buildVectors, N, P, VECTORS_URL, vectorsJson } from "./tools/gen_vectors.ts";

// ---- tiny assertion helpers (std-free) -----------------------------------------------------------

function assert(cond: unknown, msg = "assertion failed"): asserts cond {
  if (!cond) throw new Error(msg);
}
function assertEq<T>(actual: T, expected: T, msg = "") {
  const a = JSON.stringify(actual, replacer);
  const e = JSON.stringify(expected, replacer);
  if (a !== e) throw new Error(`${msg}\n  expected: ${e}\n  actual:   ${a}`);
}
function replacer(_k: string, v: unknown) {
  return v instanceof Uint8Array ? `hex:${bytesToHex(v)}` : v;
}
function assertThrows(fn: () => unknown, cls: new (...a: never[]) => Error, msg = "") {
  try {
    fn();
  } catch (e) {
    if (e instanceof cls) return;
    throw new Error(`${msg}: threw ${(e as Error)?.name} instead of ${cls.name}`);
  }
  throw new Error(`${msg}: did not throw`);
}
const b64d = (s: string) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
const enc = (s: string) => new TextEncoder().encode(s);
const dec = (b: Uint8Array) => new TextDecoder().decode(b);

// Deterministic PRNG (mulberry32) for property tests.
function prng(seed: number) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
const randInt = (r: () => number, n: number) => Math.floor(r() * n);
const randBytes = (r: () => number, n: number) => Uint8Array.from({ length: n }, () => randInt(r, 256));
const BOUNDS = [0, 23, 24, 255, 256, 65535, 65536, 4294967295, 4294967296, Number.MAX_SAFE_INTEGER];
function randUint(r: () => number): number {
  switch (randInt(r, 6)) {
    case 0:
      return randInt(r, 24);
    case 1:
      return randInt(r, 256);
    case 2:
      return randInt(r, 65536);
    case 3:
      return randInt(r, 2 ** 32);
    case 4:
      return BOUNDS[randInt(r, BOUNDS.length)];
    default:
      return randInt(r, 2 ** 21) * 2 ** 32 + randInt(r, 2 ** 32);
  }
}

// ---- vectors ---------------------------------------------------------------------------------

interface Vectors {
  note: string;
  valid: {
    name: string;
    private_key_pkcs8_b64: string;
    public_key_b64: string;
    fields: QrFields;
    signed_hex: string;
    sig_hex: string;
    qr: string;
  }[];
  invalid: { name: string; qr: string; error: "BAD_QR" | "BAD_SIGNATURE"; public_key_b64: string }[];
  public_key_checks: {
    valid: { name: string; public_key_b64: string }[];
    invalid: { name: string; public_key_b64: string }[];
  };
}
const fileText = await Deno.readTextFile(VECTORS_URL);
const vectors: Vectors = JSON.parse(fileText);

Deno.test("vectors: file contains the required cases and is marked test-only", () => {
  assert(vectors.note.includes("TEST-ONLY"));
  const valid = new Set(vectors.valid.map((v) => v.name));
  const invalid = new Set(vectors.invalid.map((v) => v.name));
  for (
    const n of [
      "uint_23",
      "uint_24",
      "uint_255",
      "uint_256",
      "uint_65535",
      "uint_65536",
      "uint_2pow32",
      "eid_0",
      "uint_max_safe_int",
      "wid_leading_zero_bytes",
      "sig_r_leading_zero_byte",
      "sig_s_leading_zero_byte",
      "jvm_signed_sha256withecdsa",
      "jvm_signed_r_short_der",
      "jvm_signed_s_short_der",
      "webcrypto_signed",
      "webcrypto_signed_r_leading_zero",
      "webcrypto_signed_s_leading_zero",
    ]
  ) assert(valid.has(n), `missing valid ${n}`);
  for (
    const n of [
      "non_canonical_uint_1byte_for_small",
      "indefinite_length_array",
      "trailing_bytes",
      "wrong_prefix_rvr2",
      "base45_invalid_char_lowercase",
      "base45_triple_overflow",
      "wid_15_bytes",
      "sig_63_bytes",
      "version_2",
      "amt_0",
      "tampered_amount",
    ]
  ) assert(invalid.has(n), `missing invalid ${n}`);
  const rz = vectors.valid.find((v) => v.name === "sig_r_leading_zero_byte")!;
  const sz = vectors.valid.find((v) => v.name === "sig_s_leading_zero_byte")!;
  assert(rz.sig_hex.startsWith("00"));
  assert(sz.sig_hex.slice(64).startsWith("00"));
  // JVM signatures whose DER INTEGER was 31 bytes (value < 2^247): derToRaw had to left-pad.
  const sigOf = (n: string) => vectors.valid.find((v) => v.name === n)!.sig_hex;
  assert(/^00[0-7]/.test(sigOf("jvm_signed_r_short_der")), "jvm r short");
  assert(/^00[0-7]/.test(sigOf("jvm_signed_s_short_der").slice(64)), "jvm s short");
  assert(sigOf("webcrypto_signed_r_leading_zero").startsWith("00"), "webcrypto r zero");
  assert(sigOf("webcrypto_signed_s_leading_zero").slice(64).startsWith("00"), "webcrypto s zero");
  for (
    const n of ["off_curve_last_byte_flipped", "zero_point", "x_equals_p_alias_of_valid_point", "x_equals_p", "y_equals_p"]
  ) assert(vectors.public_key_checks.invalid.some((k) => k.name === n), `missing invalid public key ${n}`);
});

Deno.test("public keys: isValidP256PublicKey agrees with the shared public_key_checks", async () => {
  for (const k of vectors.public_key_checks.valid) assert(isValidP256PublicKey(b64d(k.public_key_b64)), k.name);
  for (const k of vectors.public_key_checks.invalid) assert(!isValidP256PublicKey(b64d(k.public_key_b64)), k.name);
  // Every key WebCrypto generates is accepted.
  for (let i = 0; i < 50; i++) {
    const kp = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"]);
    assert(isValidP256PublicKey(new Uint8Array(await crypto.subtle.exportKey("raw", kp.publicKey))));
  }
  assert(!isValidP256PublicKey(undefined as unknown as Uint8Array));
  assert(!isValidP256PublicKey([4, ...new Uint8Array(64)] as unknown as Uint8Array));
});

Deno.test("public keys: verifyQrSignature rejects invalid keys up front, without relying on WebCrypto", async () => {
  // Regression: crypto.subtle.importKey("raw") accepts off-curve points, (0,0) and x == p.
  const v = vectors.valid[0];
  const d = decodeQr(v.qr);
  assert(await verifyQrSignature(b64d(v.public_key_b64), d.signed, d.sig));
  for (const k of vectors.public_key_checks.invalid) {
    assert(!(await verifyQrSignature(b64d(k.public_key_b64), d.signed, d.sig)), k.name);
  }
  // x == p alias of the valid point (0, y0) satisfies the curve equation mod p; only x < p rejects it.
  const alias = b64d(vectors.public_key_checks.invalid.find((k) => k.name === "x_equals_p_alias_of_valid_point")!.public_key_b64);
  assertEq(bytesToHex(alias.slice(1, 33)), P.toString(16));
});

Deno.test("malleability: (r, n-s) also verifies and yields a different QR with the same (kid, ctr)", async () => {
  // Documents the invariant in the qr.ts header: never dedupe on the QR string or sig bytes.
  for (const v of vectors.valid) {
    const d = decodeQr(v.qr);
    const s = BigInt("0x" + bytesToHex(d.sig.slice(32)));
    const sig2 = new Uint8Array(64);
    sig2.set(d.sig.slice(0, 32));
    sig2.set(hexToBytes((N - s).toString(16).padStart(64, "0")), 32);
    const qr2 = encodeQr(d, sig2);
    assert(qr2 !== v.qr, v.name);
    const d2 = decodeQr(qr2);
    assertEq([d2.kid, d2.ctr, bytesToHex(d2.signed)], [d.kid, d.ctr, bytesToHex(d.signed)], v.name);
    assert(await verifyQrSignature(b64d(v.public_key_b64), d2.signed, d2.sig), `${v.name} n-s`);
  }
});

Deno.test("vectors: eid 0 vector round-trips like any other uint", async () => {
  const v = vectors.valid.find((x) => x.name === "eid_0")!;
  assert(v, "missing eid_0 vector");
  assertEq(v.fields.eid, 0);
  const d = decodeQr(v.qr);
  assertEq(d.eid, 0);
  assertEq(encodeQr(v.fields, hexToBytes(v.sig_hex)), v.qr);
  assert(await verifyQrSignature(b64d(v.public_key_b64), d.signed, d.sig));
});

Deno.test("vectors: every valid vector encodes, decodes and verifies", async () => {
  for (const v of vectors.valid) {
    const sig = hexToBytes(v.sig_hex);
    const pub = b64d(v.public_key_b64);
    assertEq(bytesToHex(signedBytes(v.fields)), v.signed_hex, v.name);
    assertEq(encodeQr(v.fields, sig), v.qr, v.name);
    const d = decodeQr(v.qr);
    assertEq({ v: d.v, eid: d.eid, wid: d.wid, kid: d.kid, ctr: d.ctr, amt: d.amt, ts: d.ts }, v.fields, v.name);
    assertEq(bytesToHex(d.sig), v.sig_hex, v.name);
    assertEq(bytesToHex(d.signed), v.signed_hex, v.name);
    assert(await verifyQrSignature(pub, d.signed, d.sig), `${v.name} should verify`);
    const amt = v.fields.amt === Number.MAX_SAFE_INTEGER ? v.fields.amt - 1 : v.fields.amt + 1;
    assert(!(await verifyQrSignature(pub, signedBytes({ ...v.fields, amt }), d.sig)), `${v.name} tampered amt`);
    // The PKCS8 key matches the public key: sign with WebCrypto, verify with the raw key.
    const priv = await crypto.subtle.importKey("pkcs8", new Uint8Array(b64d(v.private_key_pkcs8_b64)), {
      name: "ECDSA",
      namedCurve: "P-256",
    }, false, ["sign"]);
    const s2 = new Uint8Array(await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, priv, new Uint8Array(d.signed)));
    assert(await verifyQrSignature(pub, d.signed, s2), `${v.name} webcrypto re-sign`);
  }
});

Deno.test("vectors: every invalid vector is rejected with the expected code", async () => {
  for (const v of vectors.invalid) {
    let outcome: string;
    try {
      const d = decodeQr(v.qr);
      outcome = (await verifyQrSignature(b64d(v.public_key_b64), d.signed, d.sig)) ? "OK" : "BAD_SIGNATURE";
    } catch (e) {
      if (!(e instanceof QrFormatError)) throw new Error(`${v.name} threw ${(e as Error).name}`);
      outcome = "BAD_QR";
    }
    assertEq(outcome, v.error, v.name);
  }
});

Deno.test("parity: gen_vectors.ts regenerates the committed file byte for byte", async () => {
  assertEq(vectorsJson(await buildVectors()), fileText);
});

// ---- Base45 ----------------------------------------------------------------------------------

Deno.test("base45: RFC 9285 examples", () => {
  assertEq(base45Encode(enc("AB")), "BB8");
  assertEq(base45Encode(enc("Hello!!")), "%69 VD92EX0");
  assertEq(base45Encode(enc("base-45")), "UJCLQE7W581");
  assertEq(dec(base45Decode("QED8WEX0")), "ietf!");
  assertEq(dec(base45Decode("BB8")), "AB");
  assertEq(dec(base45Decode("%69 VD92EX0")), "Hello!!");
  assertEq(dec(base45Decode("UJCLQE7W581")), "base-45");
  assertEq(base45Encode(Uint8Array.of(0xff, 0xff)), "FGW");
  assertEq(base45Encode(Uint8Array.of(0xff)), "U5");
  assertEq(base45Decode(""), new Uint8Array(0));
});

Deno.test("base45: rejects malformed input", () => {
  for (const s of ["0", "0000", "GGW", ":::", "V5", "::", "bb8", "BB#", "BBé", "BB\n"]) {
    assertThrows(() => base45Decode(s), QrFormatError, JSON.stringify(s));
  }
});

Deno.test("base45: random round trips", () => {
  const r = prng(45);
  for (let i = 0; i < 3000; i++) {
    const b = randBytes(r, randInt(r, 300));
    const s = base45Encode(b);
    assertEq(s.length, Math.floor(b.length / 2) * 3 + (b.length % 2) * 2);
    assertEq(base45Decode(s), b);
  }
});

// ---- CBOR ------------------------------------------------------------------------------------

Deno.test("cbor: shortest-form boundaries", () => {
  const cases: [number, string][] = [
    [0, "00"],
    [23, "17"],
    [24, "1818"],
    [255, "18ff"],
    [256, "190100"],
    [65535, "19ffff"],
    [65536, "1a00010000"],
    [4294967295, "1affffffff"],
    [4294967296, "1b0000000100000000"],
    [Number.MAX_SAFE_INTEGER, "1b001fffffffffffff"],
  ];
  for (const [v, h] of cases) {
    assertEq(bytesToHex(cborEncode(v)), h);
    assertEq(cborDecode(hexToBytes(h)), v);
  }
  assertEq(bytesToHex(cborEncode(new Uint8Array(0))), "40");
  assertEq(bytesToHex(cborEncode(new Uint8Array(24))), "5818" + "00".repeat(24));
  assertEq(bytesToHex(cborEncode([1, [2, 3]])), "8201820203");
});

Deno.test("cbor: encoder rejects out-of-range values", () => {
  for (const v of [-1, 1.5, Number.MAX_SAFE_INTEGER + 1, NaN, Infinity]) {
    assertThrows(() => cborEncode(v), RangeError, String(v));
  }
});

Deno.test("cbor: encoder depth limit matches the decoder (and Kotlin Cbor.encode)", () => {
  let item: CborItem = 0;
  for (let i = 0; i < CBOR_MAX_DEPTH; i++) item = [item];
  assertEq(bytesToHex(cborEncode(item)), "81".repeat(CBOR_MAX_DEPTH) + "00");
  assertThrows(() => cborEncode([item]), RangeError, "depth 9");
  assertThrows(() => cborEncode([1, new Uint8Array(2), item]), RangeError, "depth 9 sibling");
});

Deno.test("cbor: strict decoder rejections", () => {
  const bad = [
    "",
    "1800",
    "1817",
    "190000",
    "1900ff",
    "1a00000000",
    "1a0000ffff",
    "1b00000000ffffffff",
    "5800",
    "580100",
    "59000100",
    "9800",
    "990000",
    "1b0020000000000000",
    "1bffffffffffffffff",
    "5b0020000000000000",
    "9b0020000000000000",
    "9f01ff",
    "5f4101ff",
    "1f",
    "1c",
    "1d",
    "1e",
    "5c",
    "9c",
    "20",
    "3817",
    "6161",
    "a0",
    "c001",
    "f4",
    "f93c00",
    "fb3ff0000000000000",
    "0000",
    "810100",
    "18",
    "19ff",
    "4201",
    "82010282",
    "5a00010000",
    "83",
    "81".repeat(CBOR_MAX_DEPTH + 1) + "00",
  ];
  for (const h of bad) assertThrows(() => cborDecode(hexToBytes(h)), QrFormatError, h);
  // Max depth itself is accepted.
  let item: CborItem = 0;
  for (let i = 0; i < CBOR_MAX_DEPTH; i++) item = [item];
  assertEq(cborDecode(hexToBytes("81".repeat(CBOR_MAX_DEPTH) + "00")), item);
});

function randItem(r: () => number, depth: number): CborItem {
  switch (randInt(r, depth >= 3 ? 2 : 3)) {
    case 0:
      return randUint(r);
    case 1:
      return randBytes(r, randInt(r, 80));
    default:
      return Array.from({ length: randInt(r, 6) }, () => randItem(r, depth + 1));
  }
}

Deno.test("cbor: random round trips and mutation canonicality", () => {
  const r = prng(2053);
  for (let i = 0; i < 3000; i++) {
    const item = randItem(r, 0);
    const e = cborEncode(item);
    assertEq(cborDecode(e), item);
    // Mutate one byte: either rejected, or accepted input re-encodes identically.
    if (e.length > 0) {
      const m = e.slice();
      m[randInt(r, m.length)] = randInt(r, 256);
      try {
        assertEq(bytesToHex(cborEncode(cborDecode(m))), bytesToHex(m));
      } catch (err) {
        if (!(err instanceof QrFormatError)) throw err;
      }
    }
  }
});

// ---- QR payload ------------------------------------------------------------------------------

Deno.test("qr: random round trips", () => {
  const r = prng(53);
  for (let i = 0; i < 3000; i++) {
    const f: QrFields = {
      v: 1,
      eid: randUint(r),
      wid: bytesToUuid(randBytes(r, 16)),
      kid: randUint(r),
      ctr: randUint(r),
      amt: Math.max(1, randUint(r)),
      ts: randUint(r),
    };
    const sig = randBytes(r, 64);
    const qr = encodeQr(f, sig);
    assert(qr.startsWith("RVR1:") && qr.length <= 200);
    const d = decodeQr(qr);
    assertEq({ v: d.v, eid: d.eid, wid: d.wid, kid: d.kid, ctr: d.ctr, amt: d.amt, ts: d.ts }, f);
    assertEq(d.sig, sig);
    assertEq(d.signed, signedBytes(f));
    // signed == the first 7 elements of the full array (header 0x87 vs 0x88).
    const full = base45Decode(qr.slice(5));
    assertEq(full[0], 0x88);
    assertEq(d.signed[0], 0x87);
    assertEq(bytesToHex(full.slice(1, d.signed.length)), bytesToHex(d.signed.slice(1)));
  }
});

Deno.test("qr: encoder validation", () => {
  const f: QrFields = { v: 1, eid: 1, wid: "3f9c2d1e-8b7a-4c6d-9e5f-0a1b2c3d4e5f", kid: 1, ctr: 1, amt: 1, ts: 1 };
  assertThrows(() => encodeQr(f, new Uint8Array(63)), RangeError, "sig 63");
  assertThrows(() => encodeQr(f, new Uint8Array(65)), RangeError, "sig 65");
  assertThrows(() => signedBytes({ ...f, amt: 0 }), RangeError, "amt 0");
  assertThrows(() => signedBytes({ ...f, eid: -1 }), RangeError, "eid -1");
  assertThrows(() => signedBytes({ ...f, ts: 1.5 }), RangeError, "ts 1.5");
  assertThrows(() => signedBytes({ ...f, ctr: Number.MAX_SAFE_INTEGER + 1 }), RangeError, "ctr");
  assertThrows(() => signedBytes({ ...f, wid: "not-a-uuid" }), RangeError, "wid");
  // Uppercase uuid input is accepted; output is always lowercase.
  const d = decodeQr(encodeQr({ ...f, wid: f.wid.toUpperCase() }, new Uint8Array(64)));
  assertEq(d.wid, f.wid);
  assertEq(bytesToHex(uuidToBytes("00010203-0405-0607-0809-0a0b0c0d0e0f")), "000102030405060708090a0b0c0d0e0f");
  const qr = encodeQr(f, new Uint8Array(64));
  for (const s of [qr + "0".repeat(600), " " + qr, qr + " "]) assertThrows(() => decodeQr(s), QrFormatError, s);
  assertThrows(() => decodeQr(undefined as unknown as string), QrFormatError, "undefined");
});

Deno.test("verify: WebCrypto sign -> raw r||s -> verifyQrSignature round trips; bad inputs are false", async () => {
  const r = prng(9);
  const kp = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"]);
  const pub = new Uint8Array(await crypto.subtle.exportKey("raw", kp.publicKey));
  assertEq(pub.length, 65);
  for (let i = 0; i < 100; i++) {
    const f: QrFields = {
      v: 1,
      eid: 3,
      wid: bytesToUuid(randBytes(r, 16)),
      kid: 5,
      ctr: i,
      amt: 100 + i,
      ts: 1762329600 + i,
    };
    const signed = signedBytes(f);
    const sig = new Uint8Array(await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, kp.privateKey, new Uint8Array(signed)));
    const d = decodeQr(encodeQr(f, sig));
    assert(await verifyQrSignature(pub, d.signed, d.sig));
    assert(!(await verifyQrSignature(pub, signedBytes({ ...f, amt: f.amt + 1 }), d.sig)));
  }
  const signed = signedBytes({ v: 1, eid: 1, wid: bytesToUuid(new Uint8Array(16)), kid: 1, ctr: 1, amt: 1, ts: 1 });
  const sig = new Uint8Array(await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, kp.privateKey, new Uint8Array(signed)));
  assert(await verifyQrSignature(pub, signed, sig));
  assert(!(await verifyQrSignature(pub, signed, sig.slice(0, 63))));
  assert(!(await verifyQrSignature(pub, signed, new Uint8Array([...sig, 0]))));
  assert(!(await verifyQrSignature(pub, signed, new Uint8Array(64))));
  const offCurve = pub.slice();
  offCurve[64] ^= 1;
  assert(!(await verifyQrSignature(offCurve, signed, sig)));
  const wrongPrefix = pub.slice();
  wrongPrefix[0] = 0x02;
  assert(!(await verifyQrSignature(wrongPrefix, signed, sig)));
  assert(!(await verifyQrSignature(pub.slice(0, 64), signed, sig)));
  assert(!(await verifyQrSignature(new Uint8Array(65).fill(0).fill(4, 0, 1), signed, sig)));
});
