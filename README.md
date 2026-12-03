# Chutki Store Android App

Native Android Store/Partner app for Chutki.

## Production backend

- Android package: `com.chutki.store`
- API: `https://chutki-api.nurhussainpramanik15.workers.dev`
- Authentication: Cloudflare Worker JWT
- Database: shared Cloudflare D1 database `chutki-production`
- The Store app does not connect directly to D1 and contains no Firebase SDK/configuration.

The canonical Worker source is maintained in [Chutki-User-v1](https://github.com/loanwisurau16-dot/Chutki-User-v1/tree/main/cloudflare-worker). Do not deploy a separate Store Worker.

## Build

Open the project in Android Studio with JDK 17, or use the GitHub Actions workflow **Android Store Build** to build a debug APK.

The CI workflow generates a temporary debug keystore. No release signing key or production credential is stored in this repository.

## Core Store workflows

- Store partner application and Admin review
- JWT login for Store-role accounts
- Store profile and availability
- Product catalog, stock and availability; new products remain pending Admin approval
- Order accept/preparation/ready-for-pickup and pre-pickup rejection
- Server-generated pickup confirmation code
- Earnings ledger and payout requests
- Store feedback, security reports and Admin-mediated password-reset requests

Payout eligibility is calculated by the Worker from delivered orders with settled payments. Admin approval/payment remains required.
