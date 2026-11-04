# QA report: redesign on `main`

The tests ran on the Pixel 7 AVD `ravers` (Android 15, 1080×2400, 411dp wide), on a debug build, against the live Supabase project, signed in with a test account that has no bookings.

## Automated

| Check | Result |
|---|---|
| `./gradlew :app:compileDebugKotlin` | ✅ 0 errors |
| `./gradlew :app:testDebugUnitTest` | ✅ 9/9 (SwiftDateSerializer ×5, Fmt.rupees, Navigator ×2, reduced-motion specs) |
| Code review agent on the full redesign diff | 12 findings. All 12 fixed in `fcc6ce4` |
| `delete_my_account` RPC, anonymous call | ✅ `42501 permission denied` |

## Flows checked on the emulator

| Flow | Result |
|---|---|
| Cold start → splash → Home (session restored) | ✅ The splash shows the AV mark; `am start -W` TotalTime is 1.85 s on the debug build. |
| Home → product → ADD TO VAULT with no size | ✅ The hint "Pick a size…" appears and nothing is added. |
| Select size M → ADD TO VAULT | ✅ "Added to Vault" toast with VIEW; the Vault badge shows 1 and is announced as "Vault, 1 item". |
| Product detail survives rotation | ✅ |
| Party feed → event detail (lineup, tiers, event group gate) | ✅ |
| Vault: Holding, Passes empty state, Orders | ✅ |
| Vault → CHECKOUT, type a name, rotate to landscape and back | ✅ The step and the typed name survive. Before the fix, the checkout closed. |
| Partner (no purchase) shows the honest paywall | ✅ |
| Profile → Sign out shows the confirmation dialog; Cancel works | ✅ |
| Host a rave, Help (Email us), Accounts & Settings (Personal details, Download my data, Delete account) | ✅ They render, and the rows are present. Delete was not executed. |
| 360dp-wide screen (density override) | ✅ No clipping, and tab titles auto-fit. One fix: eyebrows are now single-line. |
| Remove animations (all scales 0) | ✅ No crash, and transitions become instant. |

## Scroll smoothness (`dumpsys gfxinfo`, 10–12 flings each)

| Screen | Frames | Janky |
|---|---|---|
| Home | 503 | 0.6 % |
| Party | 411 | 1.95 % |
| Vault | 424 | 0 % |

All three are within the under-5 % target, and these are debug-build numbers on an emulator.

## Not covered (needs a different account or a device)

- **Partner and chat:** swipe deck, match overlay, chat send and retry, and event chat. These need an account with an order or a paid pass. I didn't place a real order on the production database to unlock them.
- **Passes:** the QR sheet with a real ticket, which has the same dependency.
- **Login:** the login screen and OTP field. Testing them would require signing the test account out.
- **TalkBack:** a full TalkBack walkthrough. Labels and roles were checked through the uiautomator accessibility tree only.
- **Older Android:** the AGSL fallback on Android 12 and below, and Haze's blur fallback below Android 12. Only the Android 15 emulator was used.

## Screenshots

`docs/redesign/before/` and `docs/redesign/after/` hold the same screens in the same 1080×2400 viewport.
