// deno test _shared/http_test.ts   (from supabase/functions)
import { HttpError } from "./errors.ts";
import { matchRoute, parseJsonObject, readBody, route, routePath } from "./http.ts";
import { assert, assertEquals, assertRejects } from "./testing/assert.ts";

Deno.test("http: routePath strips /functions/v1/<fn> or /<fn>", () => {
  const cases: [string, string][] = [
    ["http://x/functions/v1/till/payments/redeem", "/payments/redeem"],
    ["http://x/till/payments/redeem", "/payments/redeem"],
    ["http://x/till/payments/redeem/", "/payments/redeem"],
    ["http://x/till//payments///redeem", "/payments/redeem"],
    ["http://x/till/payments/redeem?a=1#f", "/payments/redeem"],
    ["http://x/till", "/"],
    ["http://x/functions/v1/till", "/"],
    ["http://x/payments/redeem", "/payments/redeem"],
    ["http://x/functions/v1/gateway-webhook", "/"],
  ];
  for (const [u, want] of cases) {
    const fn = u.includes("gateway-webhook") ? "gateway-webhook" : "till";
    assertEquals(routePath(u, fn), want, u);
  }
  assertEquals(routePath("http://x/wallet/wallet/keys", "wallet"), "/wallet/keys");
  assertEquals(routePath("http://x/functions/v1/wallet/wallet", "wallet"), "/wallet");
});

Deno.test("http: matchRoute captures params, 404 vs 405", () => {
  const routes = [route<null>("GET", "/a/:id/b", () => Promise.resolve(new Response())), route<null>("POST", "/a", () => Promise.resolve(new Response()))];
  assertEquals(matchRoute(routes, "GET", "/a/42/b").params, { id: "42" });
  try {
    matchRoute(routes, "GET", "/a");
    throw new Error("no throw");
  } catch (e) {
    assert(e instanceof HttpError && e.status === 405 && e.headers?.allow === "POST");
  }
  try {
    matchRoute(routes, "GET", "/zzz");
    throw new Error("no throw");
  } catch (e) {
    assert(e instanceof HttpError && e.status === 404);
  }
});

Deno.test("http: readBody limit and content-length handling", async () => {
  const mk = (n: number, headers: Record<string, string> = {}) => new Request("http://x/", { method: "POST", body: new Uint8Array(n), headers });
  assertEquals((await readBody(mk(8192))).length, 8192);
  await assertRejects(() => readBody(mk(8193)));
  await assertRejects(() => readBody(mk(10, { "content-length": "abc" })));
  assertEquals((await readBody(new Request("http://x/"))).length, 0);
});

Deno.test("http: parseJsonObject", () => {
  const enc = (s: string) => new TextEncoder().encode(s);
  assertEquals(parseJsonObject(enc('{"a":1}')), { a: 1 });
  assertEquals(parseJsonObject(new Uint8Array(0), true), {});
  for (const s of ["", "[]", "1", "null", "{", '"x"']) {
    let threw = false;
    try {
      parseJsonObject(enc(s));
    } catch (e) {
      threw = e instanceof HttpError && e.code === "BAD_REQUEST";
    }
    assert(threw, s);
  }
});
