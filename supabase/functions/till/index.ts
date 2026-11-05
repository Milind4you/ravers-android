// Edge Function entry point: wires Deno.serve to the testable handler in handler.ts.
import { createClient } from "npm:@supabase/supabase-js@2.45.4";
import { productionDeps, requireServiceEnv, SERVICE_CLIENT_OPTIONS } from "../_shared/db.ts";
import { readEnv } from "../_shared/http.ts";
import { handle } from "./handler.ts";

const env = readEnv();
const { url, key } = requireServiceEnv(env);
const deps = productionDeps(createClient(url, key, SERVICE_CLIENT_OPTIONS), env);

Deno.serve((req) => handle(req, deps));
