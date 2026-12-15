# Data collection disclosure (for Google Play Data safety form)

Prepare the Play Console Data safety form from this table. Re-check against the
form's current categories before submitting.

| Play category | Collected | Shared | Optional | Purpose | Encrypted in transit |
|---|---|---|---|---|---|
| Personal info: Name | Yes | No (shown to user-chosen contacts within the app) | No | App functionality, account | Yes |
| Personal info: Email | Yes | No | No | Account management | Yes |
| Personal info: Phone number | Yes | No | Yes | App functionality | Yes |
| Location: Precise | Yes | No | Yes | App functionality (SOS, shared journeys) | Yes |
| Health info: Blood group | Yes | No | Yes | App functionality (donor matching) | Yes |
| App activity: Other user-generated content (blood requests, reports) | Yes | No | Yes | App functionality, safety | Yes |
| App info and performance: Crash logs | Yes | No | No | Analytics (stability) | Yes |
| Device or other IDs: FCM token | Yes | No | No | App functionality (notifications) | Yes |

- Users can request deletion: Yes (in app, and by email [privacy email]).
- Data is not sold. No advertising SDKs. Firebase Analytics collection is disabled in the manifest.
