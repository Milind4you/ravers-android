// deno test _shared/till_sig_test.ts   (from supabase/functions)
import { sha256Hex, tillCanonical } from "./till_sig.ts";
import { assertEquals } from "./testing/assert.ts";

Deno.test("till_sig: canonical string format", async () => {
  assertEquals(await sha256Hex(new Uint8Array(0)), "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
  assertEquals(
    await tillCanonical("get", "/tills/sync", 1800000000, new Uint8Array(0)),
    "GET\n/tills/sync\n1800000000\ne3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
  );
  assertEquals(
    await tillCanonical("POST", "/payments/redeem", "1800000000", new TextEncoder().encode("abc")),
    "POST\n/payments/redeem\n1800000000\nba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
  );
});
