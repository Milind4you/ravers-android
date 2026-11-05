// Tiny std-free assertions for the Edge Function tests (no new dependencies).

export function assert(cond: unknown, msg = "assertion failed"): asserts cond {
  if (!cond) throw new Error(msg);
}

function show(v: unknown): string {
  return JSON.stringify(v, (_k, x) => (x instanceof Uint8Array ? `bytes(${x.length})` : x));
}

export function assertEquals<T>(actual: T, expected: T, msg = ""): void {
  const a = show(actual);
  const e = show(expected);
  if (a !== e) throw new Error(`${msg}\n  expected: ${e}\n  actual:   ${a}`);
}

/** Every key in `expected` must equal the same key in `actual` (deep, via JSON). */
export function assertMatch(actual: unknown, expected: Record<string, unknown>, msg = ""): void {
  if (actual === null || typeof actual !== "object") throw new Error(`${msg}: not an object: ${show(actual)}`);
  for (const [k, v] of Object.entries(expected)) {
    const got = (actual as Record<string, unknown>)[k];
    if (show(got) !== show(v)) {
      throw new Error(`${msg}: key ${k}\n  expected: ${show(v)}\n  actual:   ${show(got)}\n  in: ${show(actual)}`);
    }
  }
}

export async function assertRejects(fn: () => Promise<unknown>, msg = "expected rejection"): Promise<Error> {
  try {
    await fn();
  } catch (e) {
    return e as Error;
  }
  throw new Error(msg);
}
