# SAFE KARACHI

**One Tap. Someone Knows. Help Starts.**
A personal and family safety app for Karachi. Founder: Haris Siddique.

SAFE KARACHI alerts the people you trust. It does not contact police, rescue
or ambulance services, and it never claims help was dispatched.

## Repository layout
| Path | What |
|---|---|
| `app/` | Android app (Kotlin, Jetpack Compose, Hilt, Room, WorkManager) |
| `core/domain/` | Pure Kotlin business logic (SOS engine, use cases) with unit tests |
| `functions/` | Backend (TypeScript): runs free on Vercel (`functions/api`) or on Firebase Cloud Functions |
| `firestore.rules`, `firestore.indexes.json` | Security rules and indexes |
| `firebase-tests/` | Rules tests against the Firestore emulator |
| `admin-dashboard/` | React admin dashboard (role-gated, audited) |
| `scripts/` | Local-only admin bootstrap script |
| `docs/` | Privacy, security, deployment, launch plan, status report |

## Quick start
See [docs/deployment-guide.md](docs/deployment-guide.md). Current status is in
[docs/final-status-report.md](docs/final-status-report.md).

## Tests
```bash
cd firebase-tests && npm ci && npm test       # 90 rules tests
cd functions && npm ci && npm test            # 37 backend tests
cd admin-dashboard && npm ci && npm test      # dashboard permission tests
./gradlew :core:domain:test                   # domain tests
```
