# Running SAFE KARACHI for free (Firebase Spark + Vercel Hobby)

No credit card needed. Firebase's free **Spark** plan provides sign-in,
the database, push notifications and App Check. The alert server runs on
Vercel's free **Hobby** plan instead of Firebase Cloud Functions.

> Vercel Hobby is meant for personal, non-commercial use. A free community
> safety pilot should fit; if SAFE KARACHI later charges money or becomes a
> company product, move to a paid plan or to Firebase Blaze. Check Vercel's
> current terms before launch.

## What runs where
| Part | Where | Cost |
|---|---|---|
| Sign-in, database, security rules | Firebase Spark | Free |
| Push notifications (FCM) | Firebase | Free |
| App Check (Play Integrity) | Firebase | Free |
| Alert server (`functions/api`) | Vercel Hobby, Mumbai region (`bom1`) | Free |
| Daily cleanup and safety sweep | Vercel cron | Free |
| Journey "not checked in" alerts every 5 minutes | Free external scheduler (optional, see step 6) | Free |

## Steps
1. **Firebase project** on the Spark plan. Location `asia-south1`. Enable Email/Password sign-in, create Firestore, add the Android app (`pk.safekarachi.app`) and a web app.
2. **Deploy rules and indexes** (works on Spark):
   `firebase deploy --only firestore:rules,firestore:indexes`
3. **Service account key** for the server: Firebase console > Project settings > Service accounts > Generate new private key. This file is a secret.
   - Paste its whole contents into Vercel as the environment variable `FIREBASE_SERVICE_ACCOUNT` (mark it Sensitive).
   - Do **not** send it in chat, commit it, or put it in the Android app or dashboard. Delete the downloaded file afterwards.
4. **Vercel project**: Import the GitHub repo in Vercel, set **Root Directory** to `functions`. Add environment variables:
   - `FIREBASE_SERVICE_ACCOUNT`: from step 3
   - `CRON_SECRET`: a long random string (Vercel sends it to the cron route)
   - `APP_CHECK_REQUIRED`: `false` at first; set `true` after step 7 works
   - `ALLOWED_ORIGINS`: the admin dashboard's address, if you host it
   Deploy. Your server address looks like `https://<project>.vercel.app`.
5. **Point the app at it**: in `gradle.properties` set `safekarachi.serverUrl=https://<project>.vercel.app`, then rebuild. For the dashboard set `VITE_SERVER_URL` in `.env.local`.
6. **Journey alerts (optional but recommended)**: Vercel's free plan only runs our scheduled job once a day. For "tell my contacts if I don't check in" to work within minutes, create a free job at an external scheduler (for example cron-job.org) that calls
   `GET https://<project>.vercel.app/api/cron/frequent` every 5 minutes with the header `Authorization: Bearer <CRON_SECRET>`.
   Without it, missed check-ins are noticed only at the daily run. Don't rely on journey alerts until this is set up.
7. **App Check**: register the Android app with Play Integrity in Firebase App Check, add your debug token for testing, then set `APP_CHECK_REQUIRED=true` in Vercel and redeploy.
8. **First admin**: `node scripts/grant-admin.mjs <projectId> <email>` (see deployment guide).

## How the server works without Firebase triggers
- `createSos` creates the incident and sends the alerts **before** it replies, so nothing is left half-done when Vercel freezes the function.
- After a contact responds, the app calls `notifySosResponse`. After the owner resolves or cancels, the app calls `notifySosClosed`. Each is processed once.
- If one of those calls fails (for example the phone went offline), the scheduled sweep finishes the work and re-sends any SOS still queued in the last 6 hours.
- Delivery states are unchanged: "sent" means Google accepted the message; "delivered" is still written only by the recipient's phone.

## Tested
`cd functions && npm test` runs the HTTP layer against the Firebase emulators:
sign-in required, App Check enforced when on, SOS fan-out before the response,
one-time response and close notifications, cron secret, and the 5-minute
re-sign-in rule for account deletion (37 tests in total).
