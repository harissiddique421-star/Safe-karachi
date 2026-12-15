# Known limitations

1. **Android app not compiled in development.** The Android SDK and Google Maven were blocked in the build container, so the app module has not been compiled, and its unit and UI tests have not run. Expect some compile fixes on first build. AndroidX library versions in `gradle/libs.versions.toml` marked `# verify` could not be checked against Google Maven.
2. **No delivery guarantee.** Push notifications depend on Google Play services, network and the recipient's phone. Data-only messages are not delivered to apps the user has force-stopped. The app shows "sent", "delivered" and "seen" honestly, but cannot guarantee anyone sees an alert.
3. **No emergency dispatch.** SAFE KARACHI never contacts police, rescue or ambulance services. It only opens the dialer for the user.
4. **Emergency numbers unverified.** See the verification report. Built-in fallback numbers (15, 1122) are labelled "not verified".
5. **App screens in English only.** Alert notifications have English, Urdu and Roman Urdu templates; the Urdu text needs review by a native speaker.
6. **Backend hosting.** Firebase Cloud Functions need Blaze billing. The free alternative is the Vercel server ([free-hosting-vercel.md](free-hosting-vercel.md)); on it, journey escalation needs an external free scheduler to run every 5 minutes, and Vercel Hobby is for non-commercial use.
7. **Journey list query** (contacts listing journeys shared with them) checks only membership in `sharingContactIds`; reading a single journey also re-checks the trust link. A removed contact could see journey titles in a list until the owner's next journey.
8. **Donor-side response screen** is not in the Android app yet. The backend callable `answerDonorRequest` exists and is tested, but donors cannot yet accept or decline contact requests in the app.
9. **No end-to-end encryption** of locations; Firebase encrypts in transit and at rest.
10. **Stolen unlocked phone** can cancel an SOS. A PIN to cancel was not implemented.
11. **SMS fallback** is not implemented (it would cost money and needs a provider; flagged as a paid service).
12. **Offline SOS** is stored locally and the user is told it was not sent; it is not sent automatically later without the user confirming.
13. **First aid links** were chosen during development and must be reviewed.
14. **Privacy policy and legal review** are drafts.
