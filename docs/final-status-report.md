# SAFE KARACHI final status report (2026-12-15)

Status key: Complete, Partially complete, Not implemented, Blocked by billing, Requires external verification.

**Overall:** backend logic, security rules and admin dashboard are complete and
tested. The Android app's code is written for every module but has **not been
compiled or run**, because the Android SDK could not be downloaded in the
development environment. Nothing is deployed.

| Feature | Status | Notes |
|---|---|---|
| Authentication (email/password, verification, reset) | Partially complete | Code written; not compiled |
| Profile and language preference | Partially complete | Not compiled; UI English only |
| SOS engine (countdown, idempotency, offline handling, crash recovery) | Partially complete | Domain logic tested 30/30; Android UI not compiled |
| SOS backend (create, fan-out, delivery states, acknowledgements) | Complete (code and tests), not deployed | 37/37 backend tests; runs free on Vercel or on Firebase Blaze |
| Honest delivery and response states | Complete | Delivered only from recipient device; no "dispatched" claims |
| Family circle (invites, accept, remove, block) | Partially complete | Rules tested; Android UI not compiled |
| Live location during SOS | Partially complete | Foreground service written; needs device test |
| Safe journey (start, arrive, extend, overdue, escalation) | Partially complete | Backend sweep tested; Android UI not compiled |
| Medical hub and first aid links | Partially complete | Links need review |
| Emergency directory | Requires external verification | No number verified yet |
| Hospitals and facilities | Requires external verification | No data added |
| Blood donors (register, search, request, report) | Partially complete | Donor-side accept/decline screen not built |
| Incident history | Partially complete | Not compiled |
| Notifications (EN/UR/Roman Urdu, lock-screen redaction) | Partially complete | Urdu needs native review |
| Privacy and security settings, export, delete account | Partially complete | Backend tested; Android not compiled |
| Firestore security rules | Complete | 90/90 emulator tests |
| Admin dashboard (overview, SOS moderation without location, users, reports, blood requests, donors, directory, audit logs, roles) | Complete (code, builds, 3 tests) | Not deployed |
| Audit logging | Complete | All admin actions and reads |
| Rate limiting and abuse reporting | Complete | |
| App Check | Partially complete | Wired; needs console registration |
| Retention (TTL, purge, legal hold) | Complete (code) | TTL policies apply on deploy |
| SMS fallback | Not implemented | Paid service |
| Android unit/UI tests | Partially complete | Written; not run |
| Real-device tests | Not implemented | Needs two phones (Phase C) |
| Documentation | Complete (drafts) | Privacy policy needs legal review |

## Paid services flagged
- None required: the free path is Firebase Spark + Vercel Hobby ([free-hosting-vercel.md](free-hosting-vercel.md)). Firebase Blaze is an optional alternative.
- reCAPTCHA Enterprise for dashboard App Check (free tier, billing account required).
- SMS fallback (not built).

## What the founder needs to do next
1. Open the repo in Android Studio and build (Phase A), or select the "SAFE KARACHI Android build" environment for a new Claude thread so it can build.
2. Create the Firebase project (free Spark plan) and the free Vercel server ([free-hosting-vercel.md](free-hosting-vercel.md)).
3. Verify emergency numbers with official sources.
4. Arrange legal review of the privacy policy.
