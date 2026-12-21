# Cross-Border Mobility Compliance

A production-oriented reference for global-mobility compliance: A1 / Certificate of Coverage (CoC), Posted Worker Notification (PWN), visa & immigration, permanent-establishment risk, tax exposure, duty of care, and modular Country Packs (e.g. Singapore MOM/IRAS) — the exact dimensions WorkFlex models in its public compliance handbook.

## Stack (exact JD parity)

- **Backend:** Java 17, Spring Boot 3.3 (REST, validation, actuator), JUnit 5
- **Frontend:** Angular 17 (standalone components), TypeScript, HttpClient
- **API style:** OAuth2 client-credentials compatible (`/api/v1/status`, employees, trips, next-actions, compliance-summary) — mirrors the public WorkFlex Open-API (employee provisioning, trip creation, compliance documents)
- **Infra:** Dockerfile (Eclipse Temurin 17 JRE), GitHub Actions CI (backend-test + frontend-build)

## Covered Countries & Country Packs

| Country | Code | Key Authorities & Frameworks Covered | Rules As Of |
|---|---|---|---|
| Singapore | SG | Ministry of Manpower (MOM) Employment Pass (SGD 5,600/mo), COMPASS Framework (40 pts), IRAS 60-day short-term tax exemption | 2026-11-28 |
| United States | US | U.S. Customs and Border Protection (CBP ESTA 90-day waiver), Internal Revenue Service (IRS 183-day Substantial Presence Test), USCIS B-1 Business Visitor (180 days) | 2026-11-29 |
| Canada | CA | Immigration, Refugees and Citizenship Canada (IRCC eTA 180-day visitor stay, IRPR Section 186(a) Business Visitor), Canada Revenue Agency (CRA 183-day Deemed Tax Residency) | 2026-12-01 |
| New Zealand | NZ | Immigration New Zealand (INZ Business Visitor 90-day stay, Accredited Employer Work Visa), Inland Revenue (IRD 92-day short-stay exemption, 183-day tax residency rule) | 2026-12-02 |
| Netherlands | NL | IND Highly Skilled Migrant salary floors (under-30 EUR 4,357/mo, 30+ EUR 5,942/mo valid 1 Jul 2026), NetherlandsWorldwide 90-day short-stay boundary, SZW Posted Workers mandatory notification | 2026-12-03 |
| United Kingdom | GB | UKVI Standard Visitor 6-month (180-day) stay, Skilled Worker GBP 41,700/yr minimum salary floor, HMRC 183-day automatic Statutory Residence Test | 2026-12-08 |
| European Union & EEA | DE, FR, NL, ES, IT, etc. | A1 / Certificate of Coverage (Regulation (EC) 883/2004), Posted Worker Notification (Directive 96/71/EC) | 2026-11-28 |

### Not covered yet

- Singapore S Pass quota and monthly tier levy allocations are not yet modeled in the rules engine.
- Singapore Tech.Pass and ONE Pass specialized executive criteria are deferred to enterprise immigration counsel.
- New Zealand bilateral Double Taxation Agreement (DTA) extensions to 183 days, the 275-day non-resident remote-visitor exception, and NZeTA visa-waiver country eligibility lists are not yet modeled in the rules engine.
- Netherlands reduced IND orientation-year salary criterion (EUR 3,122/mo), EU Blue Card salary thresholds (EUR 5,942/mo standard, EUR 4,754/mo reduced), 30% expat ruling, and bilateral tax treaty PE tie-breakers are not yet modeled in the rules engine.
- United Kingdom occupation-specific going-rate tables above GBP 41,700/yr, lower Skilled Worker transition discounts, Immigration Health Surcharge calculations, and HMRC sufficient ties tests are not yet modeled in the rules engine.

## Legal Disclaimer

Not legal or tax advice - check the official source.

## The `rea` fix — traveler next-action inbox

G2 reviewers (4.8/5, 27 reviews) consistently flag two UX gaps:

1. **Credit / charging logic is not intuitive** on first use.
2. **Next required action is not transparent** for first-time travelers; standardised wording does not match clients' internal terminology.

This repo ships a fix for both:

- `ComplianceEngine.assess()` returns an ordered `NextAction` list with plain-language title, internal → WorkFlex term mapping, owner, due date and document type.
- `TerminologyMap` maps internal vocabulary (`WFA`, `PWN`, `A1 cert`) to canonical WorkFlex terms.
- `CreditLedger.price()` returns a full transparent breakdown (base + compliance + documents) with an explanation string.
- Angular `TravelerChecklistComponent` renders the next-action inbox with badge, due date and required flag.

## Travel Entry Requirement Checker

`TravelEntryChecker.assess(destinationCountry, durationDays)` answers, for any traveler, which duration-based entry and tax-presence rules in a country's pack a stay is within — before a booking is made:

- Every duration-based rule in the pack is evaluated automatically: **11/11 duration controls across the 5 supported packs (SG, US, CA, NZ, NL)**. Salary floors, COMPASS points and notification duties are counted as skipped, never compared against a day count.
- Each result carries its rule id, threshold in days, within/exceeds verdict, official `source_url` and `checked_on` date, so every verdict can be traced to its clause.
- Blank or unsupported destinations and non-positive durations fail with a message saying what to pass next; a pack that fails to load is wrapped with the exact pack path to check.

```java
var assessment = new TravelEntryChecker().assess("SG", 61);
// destinationCountry=SG, rulesChecked=1, nonDurationRulesSkipped=2
// results().get(0): SG-IRAS-TAX-EXPOSURE-003, threshold 60 days, withinLimit=false, source iras.gov.sg
```

### Limits

Duration rules only: it does not decide nationality-specific visa eligibility, does not file anything with an authority, and thresholds are pack data as of each rule's `checked_on` date — recheck the official source before relying on a verdict.

## Resilient Credit Service

`ResilientCreditService` (`src/main/java/com/soumyadebnath/mobility/compliance/ResilientCreditService.java`) wraps `CreditLedger.price()` with per-tenant locking, idempotency-key replay/conflict checks, pre-mutation persistence rollback, and conservation-invariant auditing:

- **Idempotency & conflict detection**: Replaying the same `(tenantId, idempotencyKey)` and payload returns the original receipt (`replayed=true`) without double-charging; reusing a key with a different payload throws `IDEMPOTENCY_CONFLICT`.
- **Transaction boundary & rollback**: The `PersistHook` executes before in-memory balance, version, or audit log state is mutated, and failures surface as `PERSIST_FAILED` (cause preserved) so retries succeed cleanly.
- **Concurrency & conservation**: Per-tenant `ReentrantLock` serializes concurrent debits and `verifyConservation(tenantId)` verifies `initialBalance + sum(deltas) == balance`.

```java
var svc = new ResilientCreditService();
svc.initTenant("acme", 200);
var receipt = svc.chargeTrip(
    new ResilientCreditService.ChargeRequest("acme", "trip-001", 14, true, true, false),
    candidate -> repository.save(candidate)
);
boolean intact = svc.verifyConservation("acme"); // true
```

### Limits

In-memory per-tenant locking only: distributed multi-node consensus, database row-level locking, and dead-letter retry queues are not modeled yet.

## Run

```bash
# Backend
gradle test --no-daemon
gradle bootJar --no-daemon
# Frontend
cd frontend && npm ci && npm run build
```

## Tests

- 5 engine/ledger/terminology unit tests
- 5 Singapore MOM/IRAS country pack compliance tests
- 4 United States CBP/IRS/USCIS country pack compliance tests
- 3 Canada IRCC/CRA country pack compliance tests
- 4 New Zealand INZ/IRD country pack compliance and error-handling tests
- 5 Netherlands IND/NetherlandsWorldwide/SZW country pack refusal and worked-example tests (before: 0/4 NL checks; after: 5/5 passing via `gradle test --no-daemon`)
- 5 United Kingdom UKVI/HMRC country pack tests (`packs/gb/rules.json` as of 2026-12-08; before: `0/4` GB checks -> after: `5/5` via `gradle test --no-daemon --tests "*UnitedKingdomComplianceTest"`, `13/13` cross-pack duration checks)
- 2 controller MockMvc tests (status + next-actions)
- 7 protocol unit tests (canonical hashing, proof validation, chain continuity, tamper detection)
- 1 OIDC token validator test
- 6 real-time context feature pipeline & 10-case eval suite tests (before: `0/10` missing -> after: `10/10` passing via `gradle test --no-daemon --tests "*ContextFeaturePipelineTest"`)
- 8 travel entry checker tests (normal, empty, malformed, boundary at the SG 60-day threshold, pack-load failure, monotonicity/source property, all-packs coverage: before `0/11` duration controls -> after `11/11` via `gradle test --no-daemon --tests "*TravelEntryCheckerTest"`)

## Verifiable Compliance Audit Protocol

To provide cryptographically verifiable compliance transitions without external dependencies, `ComplianceAuditProtocol` computes deterministic state commitments and generates verifiable execution proofs:

- **State Hashing:** Canonical SHA-256 digest over normalized employee identifier, normalized destination country, trip duration, and lexicographically sorted compliance actions.
- **State Proofs:** `ComplianceStateProof` links sequence numbers, previous state commitments, current state hashes, and timestamp with an HMAC-SHA256 verification digest.
- **Chain Verification:** `verifyChain` validates sequence continuity and cryptographic linking across multi-step evaluations.

### Runnable Example

```java
ComplianceAuditProtocol protocol = new ComplianceAuditProtocol();
String stateHash = protocol.computeStateHash("EMP-1001", "DE", 14, List.of("A1_CERTIFICATE", "POSTED_WORKER_NOTIFICATION"));
ComplianceStateProof proof = protocol.generateProof(0, ComplianceAuditProtocol.GENESIS_PREVIOUS_HASH, stateHash, System.currentTimeMillis() / 1000, secretKey);

boolean isValid = protocol.verifyProof(proof, secretKey);
// isValid == true
```

### Protocol Limits
- Verifies deterministic commitment consistency and chain continuity in-memory; external distributed consensus anchors are not implemented in this reference layer.

## Real-Time Context Feature Pipeline

`ContextFeaturePipeline` resolves point-in-time cumulative stay history, 183-day Permanent Establishment headroom, and staleness TTL flags for downstream ML/decision scoring:

- **Freshness SLA Enforcement:** Marks feature vectors stale when `nowEpochSeconds - updatedAtEpochSeconds > maxStalenessSeconds`.
- **Measured Eval Suite (`gradle test --no-daemon --tests "*ContextFeaturePipelineTest"`):** `0/10` before implementation -> `10/10` fixed context cases passing after.

```java
ContextFeaturePipeline pipeline = new ContextFeaturePipeline();
var summary = pipeline.evaluateEvalSuite(ContextFeaturePipeline.DEFAULT_EVAL_CASES);
// summary.passed() == 10, summary.total() == 10
```

### Limits
- Resolves synchronous in-memory snapshots via `sourceResolver`; remote Kafka/SQL stream materialization and asynchronous multi-store joins are not covered yet.

## Platform Environment Provisioning Guard

`EnvironmentProvisioningGuard` validates declarative cloud environment manifests against active `CountryPackRegistry` residency packs, enforces production multi-replica/encryption/CPU bounds, reconciles module version drift (`CREATE`/`UPDATE`/`NOOP`), and produces deterministic `SHA-256` configuration digests:

- **Guardrails & Drift Plan:** Blocks unsupported residency packs, deprecated modules, single-replica or unencrypted `PROD` specs, and node CPU quota breaches before applying changes.
- **Measured Eval Suite (`gradle test --no-daemon --tests "*EnvironmentProvisioningGuardTest"`):** `2/12` unguarded baseline -> `12/12` fixed provisioning cases passing after guard enforcement.

```java
EnvironmentProvisioningGuard guard = new EnvironmentProvisioningGuard(new CountryPackRegistry());
var summary = guard.evaluateEvalSuite(EnvironmentProvisioningGuard.DEFAULT_EVAL_CASES, moduleCatalog);
// summary.baselinePassed() == 2, summary.passed() == 12, summary.total() == 12
```

### Guard Limits
- Validates and plans deterministic module drift against in-memory catalogs and residency packs; live Terraform/OpenTofu state locking and cloud provider API calls are out of scope.

## Truthfulness boundary

Rule set is deterministic and illustrative — it does not file A1/PWN applications with real authorities and does not constitute legal advice. Production filing requires licensed compliance counsel and integration with national portals (e.g. EasyGov.swiss for Switzerland, Altinn for Norway).
