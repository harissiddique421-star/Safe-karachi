# Deployment guide

## 0. Prerequisites
- Android Studio (latest stable) with Android SDK 36, JDK 21.
- Node.js 22 and `npm`.
- A Google account that owns a Firebase project.

## 1. Firebase project
1. Create a project at console.firebase.google.com. Pick a Cloud Firestore location close to Pakistan (for example `asia-south1`, Mumbai). The location cannot be changed later.
2. Enable **Authentication > Email/Password**.
3. Create a **Firestore** database in production mode.
4. Add an **Android app** with package `pk.safekarachi.app`, download `google-services.json` and place it in `app/`. It is git-ignored. Do not commit it.
5. Add a **Web app** for the admin dashboard and copy its config into `admin-dashboard/.env.local` (see `.env.example`).
6. Copy `.firebaserc.example` to `.firebaserc` and set your project ID.

> **No card? Use the free setup in [free-hosting-vercel.md](free-hosting-vercel.md)** instead of steps 2 and 3.

## 2. Billing (Blaze path)
Cloud Functions deployment requires the **Blaze (pay as you go)** plan. Blaze
includes a monthly no-cost quota that a small pilot is expected to stay within,
but you must add a billing account. Set a **budget alert** (for example
USD 5) in Google Cloud Billing before deploying. Without Blaze, the app still
installs and signs in, but SOS will show "Emergency request could not be
transmitted. Please call emergency services directly." because the backend is
missing. Never work around this by putting server credentials in the app.

## 3. Deploy backend
```bash
npm install -g firebase-tools
firebase login
firebase deploy --only firestore:rules,firestore:indexes
cd functions && npm ci && cd ..
firebase deploy --only functions
```

## 4. App Check
- Android: register the app with **Play Integrity** in App Check, then enable enforcement for Cloud Functions and Firestore after testing.
- Debug builds use the debug provider: run the app once, copy the debug token from Logcat, and add it under App Check > Manage debug tokens.
- Dashboard: create a **reCAPTCHA Enterprise** key, register it in App Check, set `VITE_APPCHECK_SITE_KEY`.

## 5. First admin
```bash
gcloud auth application-default login
cd scripts && npm install && node grant-admin.mjs <projectId> <your-email>
```
Run this only on your own computer. After that, manage admins from the dashboard.

## 6. Android build
```bash
./gradlew :app:assembleDebug
./gradlew :core:domain:test :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest   # with a device or emulator attached
```
To point a debug build at local emulators: `./gradlew :app:installDebug -Psafekarachi.useEmulators=true` and run `firebase emulators:start`.
Release builds need your own signing key (never commit it) and Play App Signing.

## 7. Admin dashboard
```bash
cd admin-dashboard && npm ci && npm run build
firebase deploy --only hosting   # after adding a hosting section, or use any static host
```
Restrict who can reach it: only admins with claims can use it, but keep the URL unlisted (`noindex` is set).

## 8. Before the pilot
Complete [emergency-directory-verification.md](emergency-directory-verification.md),
the device test plan in [pilot-launch-plan.md](pilot-launch-plan.md), and legal review.
