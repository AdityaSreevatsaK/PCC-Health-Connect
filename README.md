# PCC Health Connect

Proposed Android companion for importing selected health measurements through Android Health Connect. This repository is a planning foundation only; no Android application, backend connection or deployment is implemented.

## Design

- Kotlin and the AndroidX Health Connect client; read-only permissions, granted per metric.
- A separately authenticated service owns authoritative records and authorises each device for one profile.
- Use platform activity aggregates rather than summing overlapping source records.
- Local availability checks, explicit consent, permission revocation and a manual fallback are required.
- No telemetry, third-party AI processing, live records or secrets in source, logs or tests.

See [technical plan](docs/TECHNICAL_PLAN.md) and [acceptance plan](docs/ACCEPTANCE.md). All interfaces and implementation versions are provisional until agreed with the service maintainer. No build or installation instructions exist yet.
