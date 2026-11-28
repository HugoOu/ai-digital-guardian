# AI Digital Guardian

An AI-governed digital self-control & constitutional enforcement app for Android, natively forked from [Curbox](https://github.com/nethical6/curbox) (GPL-3.0).

## Core Architecture (v0.2.0)

- **Single-Process Guardian + Enforcer**: Fuses the AI Digital Guardian policy engine (`com.guardian.app`) directly into the Curbox accessibility/blocker runtime in a single process to eliminate IPC latency, wrong-app blocking races, and split-state drift.
- **Digital Constitution & PolicyComparator**: Deterministic policy comparator (`STRICTER`, `WEAKER`, `MIXED`, `EQUIVALENT`) covering `allowedIntents`, `ruleChangeCooldownHours`, cross-midnight sleep intervals (`start == end` rejected), and Fail-Closed corrupt config backups.
- **Per-App Dynamic Quotas & Real Session Enforcement**: Enforces LLM-granted session durations directly in `GuardianEnforcementBridge` with 1-minute pre-expiry heads-up notifications, immediate auto-lock on expiry, and mealtime `limited_entertainment` quotas alongside strict task-only restrictions.
- **Midnight-Safe Cooldowns**: Separates daily grant counts from unbounded `lastGrantTimestampMs` lookups in SQLite (`WAL`).
- **Verifiable Onboarding & Live Health Check**: Refuses to claim protection unless Accessibility, System Overlay, Usage Stats, and Battery Optimization Whitelist are all verified active.

## Credits & License

Forked from upstream [nethical6/curbox](https://github.com/nethical6/curbox). Licensed under the **GNU General Public License v3.0** (see `LICENSE`).
