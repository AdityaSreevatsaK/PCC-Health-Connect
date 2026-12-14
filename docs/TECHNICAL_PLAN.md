# Proposed technical plan

Status: design only, not an implemented or approved service contract.

## Components

| Component | Proposed responsibility |
| --- | --- |
| Capability screen | Discover provider availability, supported features and current grants |
| Reader | Read permitted activity aggregates and individual measurements |
| Sync coordinator | Bounded batches, local checkpoint, retries and permission-aware cancellation |
| Credential store | Platform Keystore-protected device credentials; no shared login secret |
| Service adapter | HTTPS to an approved endpoint, explicit acknowledgement and revocation handling |

Start with a foreground-only, network-disabled feasibility app. Verify AndroidX Health Connect stable 1.1.0 and compatible Android build tools before pinning; Android 9+ is the proposed functional minimum (provider availability required). On Android 14+ Health Connect is integrated into Android; older supported devices require the provider app. Check feature availability at runtime, not OS version alone.

## Data semantics

- Activity: steps and distance are independent daily totals, calculated using Health Connect aggregation over an explicit date and time-zone interval. Do not add totals from multiple overlapping devices or sources. Missing is not zero.
- Weight: individual readings with stable source identity and observation time; no unreviewed merging of distinct observations. Hydration and exercise may be read only after separate permission and coverage verification.
- Each device credential is bound to a single service-side profile. The client must not be able to change that binding. The service rejects expired, revoked or out-of-scope credentials.
- Use idempotent batch identifiers, bounded requests, revision-aware replacement of daily snapshots and acknowledgements before checkpoint advancement. Late changes require reconciliation; expired cursors and incomplete history must be visible, not silently treated as deletion.
- Do not retain raw activity streams on the service. Keep only necessary aggregates and bounded source metadata. Any local queues or checkpoints containing sensitive data require approved protection and deletion semantics.
- Background work is optional and requires a supported feature, explicit grant and consent. Scheduling is inexact; foreground sync remains available. Permission loss cancels affected work, does not imply deletion of source records, and is surfaced as stale coverage.

## Delivery phases

1. Verify build environment, provider availability, per-metric grants and local-only read behaviour.
2. Agree versioned service contracts, threat model, credential lifecycle and signing/update plan.
3. Build synthetic service tests and bounded synchronisation; validate failure and reconciliation behaviour.
4. Validate actual device compatibility and approved secure end-to-end synchronisation. No live data in public CI.

## Official references

- [Health Connect setup](https://developer.android.com/health-and-fitness/health-connect/get-started)
- [AndroidX Health Connect releases](https://developer.android.com/jetpack/androidx/releases/health-connect)
- [Aggregation](https://developer.android.com/health-and-fitness/health-connect/aggregate-data)
- [Synchronisation](https://developer.android.com/health-and-fitness/health-connect/sync-data)
- [History](https://developer.android.com/health-and-fitness/health-connect/read-data)
- [WorkManager requests](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)
- [Android developer verification](https://developer.android.com/developer-verification)
