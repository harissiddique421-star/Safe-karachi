# Legal and Google Play notes

> Research notes, not legal advice. SAFE KARACHI does **not** claim compliance
> with any law. A Pakistani lawyer should review before launch.

## Pakistan (checked 2026-12-15 from secondary sources)
- Several 2026 summaries report that Pakistan **has not enacted** a comprehensive personal data protection law; the Personal Data Protection Bill has been drafted and revised over several years. Status must be re-checked at launch time.
- The **Prevention of Electronic Crimes Act 2016 (PECA)**, with 2025 amendments, is the main law covering unauthorised access to data and online harms. Covert tracking or recording of a person could fall under it; the app avoids both.
- Requests from law enforcement for user data should go through a written process with a lawyer; admins should not hand over data informally. Legal holds are supported and audited.

Sources consulted:
- https://en.wikipedia.org/wiki/Personal_Data_Protection_Bill_2018
- https://bvlogic.com/b2b/pakistan/
- https://cybersilo.tech/pakistan-personal-data-protection-bill
- https://1originn.com/blog/peca-2016-explained-for-businesses/

## Google Play
- **Location permissions**: the app requests foreground location only, at the moment it is needed, with an explanation first. No background location. Policy page: https://support.google.com/googleplay/android-developer/answer/9799150
- **Foreground service type `location`**: declare it in the Play Console with a description and video of the user-initiated SOS and journey sharing flows.
- **Data safety form**: fill in from [data-collection-disclosure.md](data-collection-disclosure.md).
- **Health data**: blood group is collected for donor matching. Check whether Play's health apps declaration applies and complete it if asked.
- **Account deletion**: Play requires an in-app path and a web link for deletion requests. The in-app path exists; a web page with a request form is still needed.
- **Misleading claims**: store text must not say the app guarantees help or contacts emergency services.
