# Firestore rules and backend test report

Run on 2026-12-15 in the development container with firebase-tools 15.40.0
(Firestore and Auth emulators).

| Suite | Command | Result |
|---|---|---|
| Firestore rules | `cd firebase-tests && npm test` | 90 passed, 0 failed |
| Cloud Functions | `cd functions && npm test` | 37 passed, 0 failed (includes the Vercel HTTP layer) |
| Kotlin domain (SOS engine, countdown, invites, journeys) | `./gradlew :core:domain:test` (run via a scratch Gradle 8.14 build because Google Maven is blocked here) | 30 passed, 0 failed |
| Admin dashboard permission logic | `cd admin-dashboard && npm test` | 3 passed, 0 failed |
| Android app unit and UI tests | `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest` | **Not run**: the Android SDK and Google Maven are not reachable from this container |

A mutation check was done: weakening `isAuthorizedRecipient` made several
rules tests fail, then the original rule was restored.

## Security test checklist (Part 2, tests 1–10)
| Test | Covered by | Status |
|---|---|---|
| Unauthenticated access denied | rules tests | Pass |
| User cannot read another user's profile | rules tests | Pass |
| Non-contact cannot read incident or location | rules tests | Pass |
| Removed contact loses access | rules tests | Pass |
| User cannot make themselves admin | rules tests ("a user cannot become admin by writing adminRoles") | Pass |
| Admin without permission is refused | functions tests | Pass |
| Admin incident list has no location | functions test | Pass |
| Rate limit on SOS | functions test | Pass |
| Donor search hides identity | functions test | Pass |
| Account deletion removes data | functions test | Pass |
| Account deletion needs a recent sign-in | HTTP layer test (Vercel path); Cloud Functions path is code-checked only | Pass |
| Admin cannot change own role or status | functions test | Pass |
