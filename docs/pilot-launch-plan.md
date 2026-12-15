# Karachi pilot launch plan

Do not launch publicly until the SOS flow and privacy controls pass every
check in Phase C on real devices.

| Phase | Goal | Exit criteria |
|---|---|---|
| **A. Build and fix** | Compile the Android app in Android Studio, fix any compile errors, run all unit tests | `./gradlew build` passes; rules 90/90, functions 30/30, domain 30/30, dashboard 3/3 |
| **B. Backend live (staging)** | Separate staging Firebase project on Blaze with a budget alert; deploy rules, indexes, functions; App Check in monitoring mode | Callables reachable; App Check metrics show valid tokens |
| **C. Two-device test** | Two physical Android phones (one Android 13+, one older), two accounts linked by invite | SOS sent and shown as delivered on the second phone; seen and acknowledgement shown on the first; cancel during countdown sends nothing; airplane mode shows the "could not be transmitted" message; force-stop recipient and confirm the app does not claim delivery; lock screen shows no names or locations; location stops after resolve; removed contact loses access; journey reminders and escalation; data export and account deletion |
| **D. Directory and content** | Verify emergency numbers and add facilities with sources; native-speaker review of Urdu alerts; legal review of privacy policy | Every published entry verified with a source; signed-off texts |
| **E. Closed pilot (20–50 users)** | Families known to the founder, Play internal or closed testing track, written consent and briefing that the app is not an emergency service | 4 weeks with no unresolved critical bugs; feedback reviewed; abuse reports handled |
| **F. Wider release** | Play production with staged rollout (10% → 50% → 100%), App Check enforcement on, budget alerts on | Crash-free rate above 99%, no privacy incidents, support email staffed |

Roles: founder (Haris Siddique) owns go/no-go; at least two admins with
separate permissions; one person on call for the pilot.
