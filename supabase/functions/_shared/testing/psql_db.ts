// Test-only Db that runs the real SQL on LOCAL Postgres by invoking psql (Deno.Command; no new
// dependencies). Each rpc() is one psql process that switches to service_role (like the Edge
// Functions' service-role client) and calls public.wallet_svc_<name> with named arguments.
//
// Argument safety: the function name and parameter names come from RPC_SIGNATURES (checked by
// checkRpcArgs), never from input. Every value is passed as a psql variable (-v aN=value) and
// referenced as :'aN', so psql quotes it as a SQL literal; then it is cast to the declared type.
// Nothing user-supplied is interpolated into the SQL text.
//
// Env: PGBIN (default /Applications/Postgres.app/Contents/Versions/latest/bin), PGHOST
// (127.0.0.1; only local hosts are accepted), PGPORT (54329), PGUSER (postgres).

import { checkRpcArgs } from "../db.ts";
import type { Db } from "../http.ts";

export interface PgConfig {
  psql: string;
  host: string;
  port: string;
  user: string;
  database: string;
}

const LOCAL_HOSTS = new Set(["127.0.0.1", "localhost", "::1"]);
const DB_NAME_RE = /^[a-z_][a-z0-9_]{0,62}$/;

export function pgConfig(database: string): PgConfig {
  if (!DB_NAME_RE.test(database)) throw new Error(`invalid database name ${database}`);
  const env = (k: string, d: string) => Deno.env.get(k) || d;
  const host = env("PGHOST", "127.0.0.1");
  if (!LOCAL_HOSTS.has(host) && !host.startsWith("/")) throw new Error(`refusing non-local PGHOST ${host}`);
  return {
    psql: `${env("PGBIN", "/Applications/Postgres.app/Contents/Versions/latest/bin")}/psql`,
    host,
    port: env("PGPORT", "54329"),
    user: env("PGUSER", "postgres"),
    database,
  };
}

export class PsqlError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "PsqlError";
  }
}

/**
 * Runs `sql` (fed on stdin) with psql in tuples-only, unaligned mode and returns stdout.
 * `vars` become psql variables (-v name=value) for :'name' / :name references.
 */
export async function runPsql(
  cfg: PgConfig,
  sql: string,
  vars: Record<string, string> = {},
  database = cfg.database,
): Promise<string> {
  const args = ["-X", "-q", "-At", "-v", "ON_ERROR_STOP=1", "-h", cfg.host, "-p", cfg.port, "-U", cfg.user, "-d", database];
  for (const [k, v] of Object.entries(vars)) {
    if (!/^[a-z][a-z0-9_]*$/.test(k)) throw new Error(`invalid psql variable name ${k}`);
    if (v.includes("\0")) throw new Error("NUL byte in psql variable");
    args.push("-v", `${k}=${v}`);
  }
  args.push("-f", "-");
  const cmd = new Deno.Command(cfg.psql, {
    args,
    stdin: "piped",
    stdout: "piped",
    stderr: "piped",
    clearEnv: true, // no PGPASSWORD / PGSERVICE / PGOPTIONS leaking in from the caller
    env: { PGCONNECT_TIMEOUT: "10" },
  });
  const child = cmd.spawn();
  const w = child.stdin.getWriter();
  await w.write(new TextEncoder().encode(sql));
  await w.close();
  const out = await child.output();
  const stdout = new TextDecoder().decode(out.stdout);
  if (!out.success) {
    throw new PsqlError(`psql exited ${out.code}: ${new TextDecoder().decode(out.stderr).trim()}`);
  }
  return stdout;
}

/** Db implementation for integration tests. */
export class PsqlDb implements Db {
  /** Number of rpc() calls made (for assertions). */
  calls = 0;
  constructor(readonly cfg: PgConfig) {}

  async rpc(name: string, args: Record<string, unknown>): Promise<unknown> {
    const sig = checkRpcArgs(name, args);
    this.calls++;
    const vars: Record<string, string> = {};
    const parts = sig.map(([param, type], i) => {
      const v = args[param];
      if (v === null || v === undefined) return `${param} => null::${type}`;
      vars[`a${i}`] = String(v); // numbers are safe integers, booleans true/false (checkRpcArgs)
      return `${param} => :'a${i}'::${type}`;
    });
    const sql = `set role service_role;\nselect public.wallet_svc_${name}(${parts.join(", ")})::text;\n`;
    const out = (await runPsql(this.cfg, sql, vars)).trim();
    return out === "" ? null : JSON.parse(out);
  }

  /** Superuser query helper for assertions: returns trimmed stdout (-At). */
  query(sql: string, vars: Record<string, string> = {}): Promise<string> {
    return runPsql(this.cfg, sql, vars).then((s) => s.trim());
  }

  async queryJson<T = unknown>(sql: string, vars: Record<string, string> = {}): Promise<T> {
    return JSON.parse(await this.query(sql, vars)) as T;
  }
}
