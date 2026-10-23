# Setup

All deployment-specific values live in **`local.properties`** (build-time) and
**`composeApp/google-services.json`** (Android Firebase config). Both are gitignored.
Release signing lives in **`keystore.properties`** (also gitignored) — see [RELEASE.md](RELEASE.md).

## 1. Local config

```bash
cp local.properties.example local.properties
```

| Key | Required | What it is |
|---|---|---|
| `FIREBASE_API_KEY`, `FIREBASE_AUTH_DOMAIN`, `FIREBASE_PROJECT_ID`, `FIREBASE_STORAGE_BUCKET`, `FIREBASE_MESSAGING_SENDER_ID`, `FIREBASE_APP_ID` | yes | Firebase console → Project settings → Web app `firebaseConfig`. Not secret: access is enforced by Firebase Auth + `firestore.rules`. |
| `GEMINI_MODEL` | yes | Firebase AI Logic model, e.g. `gemini-2.0-flash`. |
| `SHEET_SCHEMA` | yes | `tracker_1` or `tracker_2` — the household sheet layout for the developer-only Sheets ledger. |
| `<schema>.SHEETS_GATEWAY_URL` | optional | `/exec` URL of the Sheets gateway (step 4). Builds without it never use the sheet — leave it out of store builds unless your granted accounts should reach the sheet there too. |

The build fails loudly when a required key is missing.

## 2. Firebase project

1. Enable **Authentication** → Email/Password (the Anonymous provider is no longer used).
2. Create a **Cloud Firestore** database, then deploy the rules:
   ```bash
   npx -y firebase-tools@latest deploy --only firestore:rules
   ```
3. Android: add an Android app with package `org.example.project`, download
   `google-services.json` into `composeApp/`.
4. Enable **Firebase AI Logic** (Gemini Developer API) and **Remote Config**
   (booleans `signup_enabled`, `chat_enabled`).
5. Strongly recommended before a public launch: enable **App Check** (Play Integrity on
   Android, App Attest on iOS, reCAPTCHA Enterprise on web) and enforce it for Firestore and
   AI Logic, so only your apps can spend your quota.

## 3. Where data lives

| Who | Ledger | Budgets / lists |
|---|---|---|
| Mobile without an account | This phone (app-private files on Android, NSUserDefaults on iOS) | This phone |
| Any account (mobile or web — the web always requires one), including Sheets-granted ones | `users/{uid}/transactions` in Firestore | `users/{uid}/budgets/{cut-off}` and `users/{uid}/settings/*` |

A Sheets-granted account's ledger lives in Firestore exactly like every other account's — the
household Google Sheet is a **read-only mirror** `apps-script/sheets-gateway.gs` pulls from
Firestore on its own (a 6-hourly trigger, plus a manual "Sync to sheet now" in Settings →
Developer). The app never reads or writes the sheet.

- Categories, income sources, payment modes and budgets start **empty** — users create, rename and delete their own.
- When a phone user signs in or creates an account, everything on the phone is uploaded to the account (lists merged, missing budgets copied, transactions written under their own ids so a retry never duplicates them), then cleared from the phone.
- Accounts re-read their data whenever the app returns to the foreground, so web and phone stay in sync.
- Budgets run per **cut-off** (the 1st–15th `YYYY-MM-1`, the 16th–end `YYYY-MM-2`) or per **month** (`YYYY-MM`), chosen in Settings → "How you budget" (`settings/preferences.budgetCycle`). Both sets are kept, so switching back restores the old figures.

## 4. Granting Sheets access (developer only)

The household sheet is a developer option, invisible to everyone else: the **Developer** section
in Settings (with the "Sync to sheet now" button) only appears for accounts holding a grant. The
sheet itself is reachable only through `apps-script/sheets-gateway.gs`, which verifies the caller's
Firebase ID token and an allow-list before running a sync on their behalf. To grant an account:

1. Find the user's **uid** in Firebase console → Authentication.
2. In Firestore, create document `users/{uid}/access/ledger` with field `source` = `"sheets"`.
   Clients can't write this path, so nobody can grant it to themselves.
3. Add the same uid to the gateway's `ALLOWED_UIDS` script property — this both lets that account
   trigger a manual sync and includes their Firestore ledger in what gets mirrored into the sheet.

Deploying the gateway (once per spreadsheet), its script properties and the one-time
`setUpSyncTrigger` run are described at the top of `apps-script/sheets-gateway.gs`; its OAuth
scopes live in `apps-script/appsscript.json` (paste into the project's manifest). After updating
the script, deploy a **new version of the existing deployment** so the `/exec` URL stays the same.
Afterwards, remove "Anyone with the link" sharing from the sheet — the app no longer uses a Sheets
API key, and nothing but the gateway script itself should be able to read or write it.

## 5. Free app, feature flags for later

The app is currently free: there's no paywall and no payment flow anywhere, so anyone can sign up
and use cloud sync. Two Firebase Remote Config booleans (§2) gate what's publicly reachable
without a new release:

- `signup_enabled` — hides "Create an account" everywhere (web, mobile, desktop) when off. Turn it
  off once the app should be invite-only or a paid version is being prepared. Your own account,
  and any account granted the household sheet (§4), only ever needs "Sign in", which isn't gated
  by this flag — so switching it off doesn't lock you out.
- `chat_enabled` — hides the AI assistant when off.

`WEB_APP_URL` (one per schema, like `SHEETS_GATEWAY_URL` in §4) is where a non-web platform sends
people to sign up instead of showing a native form, for whenever `signup_enabled` is on there too:

```properties
# local.properties
tracker_1.WEB_APP_URL=https://soy-cmp-c10ca.web.app
tracker_2.WEB_APP_URL=https://noceco-bills.web.app
```

Leaving it blank falls back to the native sign-up form on every platform.

## 6. Build & deploy the web app

```bash
./gradlew :composeApp:wasmJsBrowserDistribution
.\scripts\deploy-all.ps1            # builds + deploys tracker_1 and tracker_2 hosting targets
```

## 7. Tests

```bash
./gradlew :composeApp:jvmTest
```
