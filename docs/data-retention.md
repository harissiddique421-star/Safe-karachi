# Data retention policy

| Data | Retention | How it is enforced |
|---|---|---|
| SOS location points (`sosIncidents/*/locations`) | Max 31 days | Firestore TTL on `expireAt` (rules cap it at 31 days) |
| Last location on an incident | Cleared when the incident is resolved or cancelled | Security rules require it to be removed on close |
| Closed SOS incidents and their recipients/events | 90 days after closing | `expireAt` set on close; daily `retentionSweep` deletes recursively unless `legalHold` is true |
| Invites | Expire after 48 hours (max 7 days) | TTL on `expiresAt`; rules reject expired invites |
| Notifications | 90 days | TTL on `expireAt` |
| Audit logs | 365 days | TTL on `expireAt` |
| Rate-limit counters, idempotency records, donor match tokens | Hours to 7 days | TTL on `expireAt` |
| Donor contact requests | 7 days | TTL on `expireAt` |
| Account data | Until the user deletes the account | `deleteMyAccount` callable |
| Crash reports | Crashlytics default retention (check the current value in Firebase docs before publishing) | Firebase setting |

TTL deletion in Firestore usually happens within 24 hours of expiry, not
instantly. Legal holds can only be set by an admin with `review_incidents`
permission and are audit-logged.
