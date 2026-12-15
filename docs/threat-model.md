# Threat model (STRIDE summary)

| # | Threat | Example | Mitigation | Test |
|---|---|---|---|---|
| 1 | Stalker adds themselves as a contact | Creates `trustedContacts` doc under a victim | Contacts can only be created by redeeming the owner's own one-time invite; blocked users cannot redeem | rules tests "nobody can add an accepted contact without an invite", "a blocked user cannot redeem the owner invite" |
| 2 | Former contact keeps tracking | Reads incident after removal | `isAuthorizedRecipient` re-checks the accepted contact link on every read | rules test "contact whose trust was revoked loses access immediately" |
| 3 | Fake SOS spam / harassment of contacts | Script calls `createSos` repeatedly | Server rate limit 5/hour, App Check, idempotency | functions test "rate limit applies to new incidents only" |
| 4 | Forged delivery evidence | Owner marks recipients "delivered" | Only the recipient can write `delivered`/`seen`/response | rules tests "owner cannot forge an acknowledgement", "recipient cannot mark delivery failed or sent" |
| 5 | Client sends arbitrary push | Abuse FCM to message strangers | No FCM keys on clients; backend-only fan-out | design + code review |
| 6 | Self-promotion to admin | User writes `adminRoles` or claims | `adminRoles` write false; claims set only by backend/bootstrap; self-role change refused | rules test "a user cannot become admin by writing adminRoles" |
| 7 | Rogue admin surveillance | Admin browses live locations | No admin read on incidents/locations; admin lists exclude location; every read audit-logged | functions test "incident review never returns location" |
| 8 | Location leak via logs | Coordinates in Crashlytics | `SafeLog.scrub`; no coordinates in log messages | `SafeLogTest` |
| 9 | Location leak via lock screen | Notification text shows details | Private visibility with redacted public version | manual device test |
| 10 | Donor identity scraping | Search returns phone numbers | Search returns opaque match tokens only; donor chooses to share | functions test "search returns only consenting verified donors, with no identity" |
| 11 | Fraudulent blood requests | Scam asking for money | Requests hidden until reviewed; reporting | rules + dashboard |
| 12 | Stolen phone | Thief cancels SOS / reads alerts | Device lock screen; redacted notifications; remote sign-out by deleting account or admin suspension | known limitation |
| 13 | Account takeover then deletion | Attacker deletes account | Deletion requires a fresh sign-in | code check only, no test yet |
| 14 | Replay of old location | Backdated `capturedAt` | Rules require capturedAt within 24 h and not in the future | rules test "invalid coordinates are rejected" (timestamp bounds not separately tested) |
| 15 | Denial of service on backend | Flood callables | App Check, rate limits, Firebase quotas | — |

Residual risks are in [known-limitations.md](known-limitations.md).
