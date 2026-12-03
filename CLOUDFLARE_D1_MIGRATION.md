# Chutki Store — Cloudflare D1 migration status

## Target architecture

- One shared Cloudflare Worker: `chutki-api`
- One shared Cloudflare D1 database: `chutki-production`
- Android Store app uses HTTPS Worker endpoints and JWT; no direct D1 credentials.
- Firebase Authentication, Realtime Database, Firebase Storage and Google Services plugin/configuration have been removed from this migration branch.
- Payment methods remain COD, UPI (subject to Admin verification), and Wallet. Card payments are not part of this Store flow.

## Implemented Worker contracts

- Store partner application: `POST /api/store/applications`
- Admin application queue and review: `GET /api/admin/store-applications`, `POST /api/admin/store-applications/review`
- Store JWT login and identity: `POST /api/auth/login`, `GET /api/auth/me`
- Store profile: `GET|PUT /api/store/profile`
- Availability: `POST /api/store/open-status`
- Orders: `GET /api/store/orders`, `POST /api/store/orders/status`, `POST /api/store/orders/reject`, `POST /api/store/orders/ready-for-pickup`
- Products: `GET|POST /api/store/products`, `PUT|DELETE /api/store/products/:id`
- Earnings and payouts: `GET /api/store/earnings`, `GET|POST /api/store/payouts`
- Feedback: `GET|POST /api/store/feedback`
- Security: `GET /api/store/security-context`, `POST /api/store/security/report`, `POST /api/store/security/clear`
- Password reset request: `POST /api/auth/forgot-password` (submitted to Admin support queue)

## Android migration

- `CloudflareStoreRepository` is wired into MainActivity and the background order monitor.
- Legacy Firebase repository and dependencies are removed.
- Store registration now submits an application; it does not create an active Store login until Admin review.
- Store login is restricted to `role=store`.
- Product data maps category, MRP, discount, availability and Admin approval state.
- Store order-ready transition displays the random pickup code returned by the Worker.
- Earnings are read-only calculations from D1 orders; client-side code cannot write its own ledger.
- Payout requests are limited by settled earnings and reserved against duplicate requests.
- Admin-only commission and inventory approval controls remain in the Admin panel.

## Validation and remaining gates

- Worker JavaScript CI passed for the merged Store API routes.
- D1 `EXPLAIN` checks passed for the new Store SQL against the existing production schema; these checks did not write rows.
- Shared Worker was updated in place; D1 database and bindings were preserved.
- Android Store debug APK build is the current merge gate.
- Device-level end-to-end verification is still required for Store registration/review, product approval, order-ready pickup-code handoff, payout review and feedback resolution.
- Push notification delivery has not been newly verified; the Store app currently relies on the existing polling/background monitor.

## Data safety

No production D1 reset, drop, export/import, or schema migration was performed. Existing production rows were preserved.
