# RAVERS.IN security review — 27 Nov 2026

Covers both apps (Android `Ravers-android`, iOS `Ravers-ios`) and the shared Supabase backend.

## Fixed today (live and tested)

| # | Severity | What was wrong | Fix |
|---|----------|----------------|-----|
| 1 | **Critical** | Shop order prices came from the phone. A modified app could order a ₹4,499 hoodie for ₹1, and `order-payment` would charge Cashfree that ₹1. | `place_product_order` checks every price against the server price list (`wallet.catalog_prices`). Unknown products are refused. Test: ₹1 hoodie refused; honest order total ₹8,998. |
| 2 | **High** | Pass bookings kept the phone's price, name and perks. A ₹799 pass could be stored as "VIP DECK" for ₹1, and the door scanner would show the fake name. | `book_ticket` takes the price, name, perks and capacity from the party on the server. Test: fake ₹1 / "VIP DECK" was stored as ₹799 × 2 = ₹1,598, "Main Floor · Phase 1". |
| 3 | **High** | No seat limit on the server, so passes could be oversold. | `book_ticket` locks the pass and refuses with `SOLD_OUT` past capacity. Made-up passes are refused with `NOT_FOUND`. |
| 4 | **Medium** | No rate limits. One account could flood chat, swipes, reports, bookings or orders. | Database triggers: 30 messages/min, 20 party-chat messages/min, 120 swipes/min, 10 reports/hour, 20 bookings and 20 orders per 10 min, 20 saved payments/hour. Test: bookings stop at 20. |
| 5 | **Medium** | iOS asked for Face ID without the required permission text, so the app would crash at the payment confirm. | `NSFaceIDUsageDescription` added; camera text now covers door scanning. |
| 6 | **Medium** | Saved payment methods: the table and the checkout function the apps call didn't exist (checkout showed an error). | Created with owner-only access. It stores only a UPI ID or card brand + last 4 digits, never full card numbers, CVV or PIN. Test: can't read or add another person's rows. |
| 7 | Low | Profile photo uploads had no type or size limit. | Images only (JPEG/PNG/WebP/HEIC), 5 MB max. Party posters already had this. |
| 8 | Low | App users held TRUNCATE/TRIGGER/REFERENCES table rights (not reachable through the API, but not needed). | Revoked; future tables won't get them either. |

Migrations: `202611270026_payment_methods`, `202611270027_security_hardening` (each has a `.down.sql`).

## Checked and already fine

- **Secrets:** all 130 Android and 42 iOS commits scanned. No service-role key, Cashfree secret, private key or password was found in the code or Git history. The apps ship only the Supabase *publishable* key, which is meant to be public. The APK was checked too. **No key needs revoking.**
- **Database access:** every table the API can reach has row-level security. Users see only their own rows; super-admin and party-admin actions are checked on the server in every function. The backup schema can't be reached through the API.
- **SQL injection:** all queries go through PostgREST/RPC parameters. The only dynamic SQL quotes names safely (`%I` with `USING`).
- **Payments:** token and Cashfree payments recalculate the price on the server. Webhooks verify Cashfree's signature.
- **Passwords:** Supabase Auth stores them as bcrypt hashes; the apps never see or store passwords.
- **HTTPS:** no `http://` links, no iOS ATS exceptions, and Android blocks plain HTTP by default.
- **Debug mode:** Android release builds are not debuggable, R8 minify is on and `allowBackup` is off. No logs print tokens, keys or emails.
- **XSS / CSRF / cookies / security headers:** both apps are native with no web views, chat and profile text show as plain text, and logins use tokens rather than cookies, so these web attacks don't apply.
- **Libraries:** every Android library is used, so none to remove.

## What you need to do (I can't do these from here)

1. **Supabase dashboard → Authentication:**
   - Turn on *Leaked password protection*.
   - Set a minimum password length of 8 or more.
   - Keep *Email OTP expiry* at 1 hour or less; this is how long password-reset links stay valid.
   - Keep *Confirm email* on.
2. **Delete the unused server functions** `order-payment`, `token-topup` and `cashfree-webhook`. The apps use `wallet` and `till`. Two of these depend on tables that no longer exist. I can delete them if you say yes.
3. **Delete the backup schema** `backup_20261126`. It holds copies of the old accounts, including password hashes and emails. I can delete it if you say yes; this can't be undone.
4. **Before launch:**
   - Switch Cashfree to production: set `GATEWAY_MODE=cashfree_production` with live keys in Supabase → Edge Functions → Secrets.
   - Turn off `test_tokens_enabled`.
   - Choose the real Partner rules.
5. **Monitoring:** rate-limit hits, refused payments and server errors appear in Supabase → Logs. Admin role changes are recorded in `wallet.admin_role_log`. Consider a log alert on "Too many requests".

## Suggested next (not urgent)

- **Library updates:** Android libraries date from late 2024 (Kotlin 2.1, Compose BOM 2024.12, Ktor 3.0.2, supabase-kt 3.0.3). No serious known issue was found, but update them in one tested pass before launch.
- **Android login link:** switch to PKCE. A different app could claim the `raverse://` link and catch an email-confirm link; PKCE makes a stolen link useless. Test this on a phone, because it changes how email links work.
- **Android session storage:** the Android login session is in the app's private storage, while iOS uses the Keychain. Fine for now; encrypting it is a hardening extra.
- **Door scanning:** add a rate limit on ticket scans (codes are random, so guessing is unlikely).
