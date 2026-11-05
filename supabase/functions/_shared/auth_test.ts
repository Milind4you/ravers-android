// deno test _shared/auth_test.ts   (from supabase/functions)
import { b64decode, b64encode, bearerToken, requireUser, requireWalletEnabled, supabaseAuth } from "./auth.ts";
import { HttpError } from "./errors.ts";
import { assert, assertEquals, assertRejects } from "./testing/assert.ts";
import { FakeAuth, FakeDb, makeDeps } from "./testing/fake.ts";

Deno.test("auth: strict base64", () => {
  assertEquals(b64decode("AQID"), new Uint8Array([1, 2, 3]));
  assertEquals(b64decode("AQ=="), new Uint8Array([1]));
  for (const s of ["", "AQ", "AQ=", "A===", "AQID\n", "AQ-_", " AQID", 5, null]) assertEquals(b64decode(s), null, String(s));
  const r = crypto.getRandomValues(new Uint8Array(65));
  assertEquals(b64decode(b64encode(r)), r);
});

Deno.test("auth: bearer token parsing", () => {
  const r = (h?: string) => new Request("http://x/", { headers: h ? { authorization: h } : {} });
  assertEquals(bearerToken(r("Bearer abc.def")), "abc.def");
  assertEquals(bearerToken(r("bearer abc")), "abc");
  assertEquals(bearerToken(r("Basic abc")), null);
  assertEquals(bearerToken(r("Bearer")), null);
  assertEquals(bearerToken(r()), null);
});

Deno.test("auth: requireUser lower-cases the id; 401 otherwise", async () => {
  const deps = makeDeps(new FakeDb(), new FakeAuth().add("t", "AAAAAAAA-1111-4111-8111-111111111111").add("weird", "not-a-uuid"));
  const req = (t: string) => new Request("http://x/", { headers: { authorization: `Bearer ${t}` } });
  assertEquals((await requireUser(req("t"), deps)).id, "aaaaaaaa-1111-4111-8111-111111111111");
  for (const t of ["nope", "weird"]) {
    const e = await assertRejects(() => requireUser(req(t), deps));
    assert(e instanceof HttpError && e.status === 401);
  }
});

Deno.test("auth: requireWalletEnabled", async () => {
  const mk = (flags: unknown) => makeDeps(new FakeDb({ flags_for: () => flags }), new FakeAuth());
  await requireWalletEnabled(mk({ wallet_enabled: true, staff: [], is_admin: false }), "u");
  const e = await assertRejects(() => requireWalletEnabled(mk({ wallet_enabled: false }), "u"));
  assert(e instanceof HttpError && e.code === "WALLET_DISABLED" && e.status === 403);
  const e2 = await assertRejects(() => requireWalletEnabled(mk(null), "u"));
  assert(!(e2 instanceof HttpError), "malformed flags are an internal error");
});

Deno.test("auth: supabaseAuth requires a confirmed, non-anonymous user", async () => {
  const users: Record<string, unknown> = {
    good: { id: "u1", email_confirmed_at: "2026-01-01T00:00:00Z", is_anonymous: false },
    unconfirmed: { id: "u2", email_confirmed_at: null },
    anon: { id: "u3", email_confirmed_at: "2026-01-01T00:00:00Z", is_anonymous: true },
  };
  const a = supabaseAuth({
    auth: {
      getUser: (jwt: string) =>
        Promise.resolve(
          jwt === "err"
            ? { data: { user: null }, error: new Error("bad jwt") }
            : { data: { user: (users[jwt] ?? null) as never }, error: null },
        ),
    },
  });
  assertEquals(await a.userFromJwt("good"), { id: "u1" });
  for (const t of ["unconfirmed", "anon", "missing", "err"]) assertEquals(await a.userFromJwt(t), null, t);
});
