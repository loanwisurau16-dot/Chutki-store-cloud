# Chutki Store — Cloudflare D1 migration

## Target architecture

- Android Store app and embedded web interface call the shared Cloudflare Worker.
- Worker authenticates users with JWT and accesses the existing shared D1 database through the `DB` binding.
- No Firebase Authentication, Realtime Database, Firebase Storage, or D1 credentials in the client.
- Payment methods remain COD, UPI (pending Admin verification), and Wallet. Card payments are not part of the Store payment flow.

## Existing Worker routes verified

The currently referenced shared Worker already exposes:

- `POST /api/auth/login` — JWT login; role must be `store`.
- `GET /api/auth/me` — authenticated identity.
- `POST /api/store/profile`, `GET /api/store/profile`, `PUT /api/store/profile`.
- `GET /api/store/orders`.
- `POST /api/store/orders/ready-for-pickup`.
- `GET|POST /api/store/products`, `PUT|DELETE /api/store/products/:id`.

The Store client must not assume these routes cover the whole legacy app. In particular, the current profile response and product schema are narrower than the legacy Firebase model.

## Work started in this branch

- Added `ChutkiApiClient.kt` as the HTTP/JWT transport layer.
- Added an Android Gradle build workflow and a non-secret `.env.example` so Gradle configuration is reproducible in CI.
- Generated a temporary CI-only debug keystore during the workflow; no signing key was committed.
- Latest debug APK build on this branch passed (2026-12-02, workflow run `46844029940`).
- Kept the existing Firebase implementation intact for now; the API client is not yet wired into `StoreRepository` or the embedded HTML UI.

## Remaining migration gates

0. The current Android `applicationId` is still `com.gossaigaon.store`; the requested target is `com.chutki.store`. Change it only after removing/updating the matching Firebase Google Services configuration, otherwise Gradle's Google Services task will fail and existing installs will not update in place.

1. Add a public, validated Store registration route to the Worker; current generic registration is not a safe Store registration contract.
2. Expand Worker APIs for profile fields, order lifecycle, inventory approval/flags, stock quantity, settings, commission rules, earnings ledger, payouts, feedback, rider/customer operational data, and security events.
3. Port Android `StoreRepository` and ViewModel to the Worker APIs; use bounded polling or refresh for updates (no direct D1 access from APK).
4. Migrate the embedded HTML Store UI off Firebase SDK and RTDB calls to the same Worker contract.
5. Remove Firebase Gradle plugins, dependencies, `google-services.json`, and Firebase configuration only after both clients no longer reference them.
6. Run Android build, API contract tests, and role/ownership tests. Do not deploy the Worker or merge the PR until those pass.

## Data safety

No D1 database was created, dropped, reset, or migrated by this branch. No production order, customer, store, or wallet data was changed.
