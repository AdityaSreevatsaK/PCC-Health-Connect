# Acceptance plan

No implementation or CI exists at this stage. All checks below are planned, not passed.

| Layer | Required evidence |
| --- | --- |
| Build | Pinned wrapper and dependencies; reproducible debug build, lint, unit tests |
| Capabilities | Unavailable/outdated provider, supported and unsupported features, partial grants, denied and revoked permissions |
| Daily totals | Overlap, local-date boundaries, empty data vs zero, late edits, deletion reconciliation, differing device coverage |
| Sync | Timeout, retry, duplicate batch, changed payload with same key, stale revision, cursor expiry, process restart, partial acknowledgement |
| Authorisation | Rejected invalid, expired or revoked credentials; no cross-profile reading or writing; enrolment replay rejected |
| Privacy | No sensitive logs, crash reports, analytics, backups of local credentials or public fixtures; safe local cleanup |
| Device | Consented real-device permission and source-coverage tests, foreground and optional background sync, signed installation/update/revocation |
| Service | Authenticated integration and restore/deletion validation owned jointly with service maintainer |

Synthetic/emulator evidence must be labelled separately from real-device acceptance. A passed build is not proof that a provider exports a particular metric or that an installed app can synchronise securely.
