# Contributor instructions

- Keep Android source, tests and native build configuration in this repository; the consuming backend owns authentication, profile assignment, records and migrations.
- Use synthetic fixtures only. Never commit credentials, signing material, actual device payloads, production endpoints or personal details.
- Request only selected read permissions, check availability and grants before each read, and fail closed on enrolment or authorisation errors.
- Do not enable network synchronisation, background collection, release signing or deployment until the respective contracts and security acceptance are agreed.
- Pin build and dependency versions after compatibility checks; avoid dynamic versions. Any CI must use least privilege, synthetic data and pinned actions, with no release credentials in untrusted jobs.
- Verify current refs, existing changes, tests and privacy risks before proposing publication. Document actual evidence and limitations; a synthetic test does not prove interoperability on physical devices.
- Update documentation with implementation changes. Do not claim functionality that has not been tested.
