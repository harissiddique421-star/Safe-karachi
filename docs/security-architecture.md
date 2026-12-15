# Security architecture

## Components
- **Android app** (Kotlin, Compose, Hilt). Holds no server credentials. Talks to Firebase with the user's own ID token and an App Check token (Play Integrity in release, debug provider in debug builds).
- **Cloud Firestore** with default-deny security rules (`firestore.rules`), tested by 90 emulator tests.
- **Cloud Functions** (Node 22, region asia-south1): the only code that creates SOS incidents, sends push notifications, searches donors, deletes accounts, and performs admin actions. Callables enforce App Check outside the emulator.
- **Admin dashboard** (React). Uses only audited callables; it has no direct database access paths of its own.

## Key decisions
1. **Server-authoritative SOS.** `createSos` validates input, applies a rate limit (5 per hour), is idempotent on a client UUID, and creates recipient records only for currently accepted contacts. Clients cannot create incidents directly (rules: `create: if false`).
2. **No client-to-client push.** Only the backend sends FCM messages, and only to tokens of authorised recipients. Messages are data-only so lock-screen text is built on the device with a redacted public version.
3. **Honest delivery states.** `sent` means FCM accepted the message. `delivered` is written only by the recipient's device when it receives the alert. `seen` and `acknowledged` are recipient actions. The app never shows "help dispatched".
4. **Location minimisation.** Location is written only while an incident is active; it is readable only by the owner and currently accepted recipients; it must be cleared on close; stored points expire within 31 days. No background location permission.
5. **Admins without surveillance.** Admin claims (`admin: true` plus a `permissions` array) are set only by the backend or a local bootstrap script. Admin callables check a specific permission, return redacted fields (incident lists never include location), and write an audit log entry. Rules give admins no read access to incidents, locations or profiles. Admins cannot change their own role or status.
6. **Abuse limits.** Rate limits on SOS, donor search, donor contact and data export. Users can block and report. No automatic punishment.
7. **Secrets.** `google-services.json`, service accounts and `.env` files are git-ignored. Logs go through `SafeLog`, which scrubs tokens, emails, phone numbers and coordinates. Crashlytics is off in debug builds.
8. **Local storage.** Only a pending SOS operation (for crash recovery) is stored in Room, in app-private storage; `allowBackup=false` and data extraction rules exclude it from backups.
9. **Account deletion** requires a fresh sign-in (token `auth_time` within 5 minutes) and deletes profile, contacts, journeys, donor data and incidents not under legal hold.

## Encryption
Firebase encrypts data in transit (TLS) and at rest (Google-managed keys).
Field-level end-to-end encryption of location was not implemented, because the
backend needs to read recipients and status to deliver alerts; this is listed
in [known-limitations.md](known-limitations.md).
