// Creates a fresh local test database for the Edge Function integration tests by reusing the DB
// suite's Supabase stubs (supabase/tests/sql/bootstrap.sql), the up migrations and
// _shared/testing/seed.sql. Never touches anything but LOCAL Postgres (see pgConfig).

import { type PgConfig, pgConfig, runPsql } from "./psql_db.ts";

const SUPABASE_DIR = new URL("../../../", import.meta.url);

function path(rel: string): string {
  return decodeURIComponent(new URL(rel, SUPABASE_DIR).pathname);
}

export const SETUP_FILES = [
  "tests/sql/bootstrap.sql",
  "migrations/202611050001_wallet_core.sql",
  "migrations/202611050002_wallet_functions.sql",
  // Same numeric order as supabase/tests/sql/run.sh (UPS).
  "migrations/202611170001_universal_tokens.sql",
  "migrations/202611170002_universal_tokens_functions.sql",
  "migrations/202611170003_token_checkout.sql",
  "migrations/202611170004_lot_expiry_cron.sql",
  "migrations/202611170005_admin_receive_test_tokens.sql",
  "migrations/202611170006_ledger_check_definer.sql",
  "migrations/202611170007_organizer_roles.sql",
  "migrations/202611170008_organizer_overview_admin_flag.sql",
  "migrations/202611210009_token_validity_1y.sql",
  "migrations/202611210010_parties.sql",
  "migrations/202611210011_party_capacity_cancel.sql",
  "migrations/202611220012_gateway_orders.sql",
  "migrations/202611220013_gateway_checkout.sql",
  "migrations/202612200033_payment_recheck.sql",
  "migrations/202612200034_bank_refunds.sql",
  "functions/_shared/testing/seed.sql",
];

/** Drops and recreates `database` (default wallet_edge_test), then applies SETUP_FILES. */
export async function setupTestDatabase(database = Deno.env.get("WALLET_EDGE_TEST_DB") || "wallet_edge_test"): Promise<PgConfig> {
  const cfg = pgConfig(database);
  if (database === "wallet_test" || database === "postgres") throw new Error(`refusing to recreate ${database}`);
  // database is validated by pgConfig (identifier regex), so it is safe in these statements.
  await runPsql(cfg, `drop database if exists ${database} with (force);\n`, {}, "postgres");
  await runPsql(cfg, `create database ${database};\n`, {}, "postgres");
  for (const f of SETUP_FILES) {
    await runPsql(cfg, await Deno.readTextFile(path(f)));
  }
  return cfg;
}

export async function dropTestDatabase(cfg: PgConfig): Promise<void> {
  await runPsql(cfg, `drop database if exists ${cfg.database} with (force);\n`, {}, "postgres");
}
