# Performance Testing

## Overview

Add a repeatable, whole-application performance test suite for the Spring Boot and Vaadin application. The suite
establishes a local and CI baseline for critical public and authenticated flows, enforces documented response-time and
error-rate thresholds, and produces durable machine-readable and human-readable reports.

The implementation uses a hybrid approach:

- Gatling Java scenarios provide protocol-level scale across the representative workload mix.
- Playwright provides a smaller browser-based smoke portion that verifies Vaadin client bootstrap, navigation, and key
  client-side interactions that protocol tests cannot faithfully represent.

Performance tests are separate from the regular unit, browserless, integration, and visual-verification suites. They run
only through an explicit Maven profile or Taskfile command.

## Goals

- Exercise the application as a whole under a repeatable concurrent load.
- Cover all critical public, authenticated, mutation, and administrative flows.
- Detect regressions in latency, throughput, errors, database availability, application stability, Vaadin bootstrap, and
  email delivery.
- Produce reports suitable for local comparison and CI artifact retention.
- Keep performance fixtures isolated from normal development data.
- Make test parameters configurable without changing source code.

## Non-goals

- Certifying production capacity or sizing production infrastructure.
- Replacing functional, browserless, security, integration, or visual tests.
- Running a five-minute performance test as part of the default `mvn test` or `mvn verify` lifecycle.
- Benchmarking external infrastructure outside the repository's application, PostgreSQL, and Mailpit boundaries.
- Guaranteeing identical timing across different developer machines, CI runners, or container configurations.

## User Stories

- As a developer, I want a single repeatable command that runs the baseline suite and clearly fails on threshold
  violations.
- As a reviewer, I want an HTML summary and JSON data that explain which flow or request regressed.
- As a maintainer, I want synthetic users and inventory records isolated from the normal development database.
- As an administrator, I want approval and alert-review flows included without sharing real credentials or user data.

## Test Profile

### Default load

| Parameter | Default |
|---|---:|
| Concurrent virtual users | 200 |
| Ramp-up | 30 seconds |
| Steady-state duration | 5 minutes |
| Maximum p95 response time | 2,000 ms |
| Maximum p99 response time | 3,000 ms |
| Allowed failed assertions | 0 |
| Allowed HTTP 5xx responses | 0 |

The runner must accept overrides through Maven system properties or environment variables so smaller smoke profiles and
larger controlled runs use the same scenarios.

### Workload mix

| Flow | Share |
|---|---:|
| Public login page | 10% |
| Login | 10% |
| Register account | 5% |
| Forgot password | 5% |
| Dashboard | 20% |
| Product catalog | 15% |
| Stock adjustment | 5% |
| Suppliers and supplier products | 10% |
| Alert review and acknowledgement | 10% |
| Pending-account approval | 10% |

The runner must preserve these weights within reasonable scheduling variance and expose actual request counts per flow in
the report.

## Functional Requirements

### PERF-01: Isolated environment

- Start dedicated PostgreSQL and Mailpit containers for each performance run using fresh storage.
- Use a dedicated Spring profile, expected to be named `performance`.
- Disable Spring Boot Docker Compose auto-start for the performance profile to prevent accidental reuse of development
  containers.
- Configure the application with the performance container connection details.
- The performance profile uses a 60-connection Hikari pool for the default 200-user workload. Up to 50 virtual users
  exercise mutation flows; after-commit event completion requires a second connection before the original is released.
  Keep spare connections for those nested transactions to avoid pool starvation. Larger runs must size the pool and
  PostgreSQL connection limit together; virtual threads do not remove this requirement.
- The PostgreSQL performance container starts with `max_connections=200`, verified by the readiness test. This allows
  two 60-connection application pools plus one dedicated session-affine notification connection per instance and
  connection headroom. `@ServiceConnection` connects directly to PostgreSQL; no transaction-mode proxy is involved.
  This provisions database capacity for replicas but does not itself start a second application instance.
- Run database migrations against the empty performance database, seed the deterministic fixture set exactly once, and
  verify the seed before measurement begins.
- Tear down containers and generated performance reports' temporary data after the run while retaining final reports under
  `target/performance-reports/`.

### PERF-02: Synthetic data

- Seed dedicated users for all required roles:
  - `ADMIN`
  - `INVENTORY_MANAGER`
  - `WAREHOUSE_STAFF`
  - `PURCHASING_MANAGER`
  - `USER`
- Seed enough products, stock balances, suppliers, product-supplier links, and low-stock alerts to avoid all virtual users
  selecting the same mutable record.
- The test-only alert-review adapter serializes mutations per alert, not across all alerts. It reloads the selected
  alert inside that lock so concurrent reviews of one fixture safely alternate acknowledgement and reopening while
  reviews of different fixtures proceed independently.
- Use deterministic prefixes for synthetic records so cleanup and diagnostics are straightforward.
- Generate unique emails and adjustment reasons for mutation scenarios.
- Registration scenarios may create pending accounts only inside the isolated database.
- Administrative approval scenarios operate only on synthetic pending accounts.
- The fixture seed must be idempotent only within a single environment initialization; startup fails if unexpected
  non-synthetic application data is present before seeding.

### PERF-03: Authentication

- Seed accounts before measurement so authentication setup does not inflate measured login latency.
- Reuse authentication state per virtual user after login.
- Keep credentials in performance fixtures or environment variables; never hard-code real credentials in reports.
- Redact passwords, reset tokens, cookies, and authorization headers from reports and logs.

### PERF-04: Protocol load scenarios

The Gatling Java suite must cover the workload mix through repeatable user journeys:

1. Load `/login` and verify a Vaadin login shell is returned.
2. Submit valid credentials and verify navigation to the configured authenticated landing route.
3. Submit a unique registration and verify pending-account feedback.
4. Submit a password-recovery request and verify the neutral response.
5. Load the dashboard and verify the expected shell and metrics initialization.
6. Browse and search the product catalog.
7. Record a unique stock adjustment and verify the updated flow response.
8. Browse suppliers and supplier-product associations.
9. Browse low-stock alert details and acknowledge a synthetic alert.
10. Approve a synthetic pending account through the administrative approval flow.

Each journey must include functional assertions. A completed request with the wrong page state, login failure, or missing
business marker counts as a failed transaction even if HTTP status is 200.

### PERF-05: Vaadin browser smoke

The Playwright portion runs with a smaller fixed concurrency, separate from the 100-user protocol total, and verifies:

- `/login` produces a usable Vaadin Flow UI.
- Login succeeds and the dashboard renders.
- Product catalog navigation completes.
- Stock adjustment form is usable.
- Supplier and alert routes initialize without reconnect loops or offline stubs.
- `/admin/account-approvals` initializes for an ADMIN account and displays pending-account controls.
- No console or unhandled page error indicates Flow initialization failure.

Browser smoke duration and concurrency are configurable and must be included in the final report as a distinct scenario.

### PERF-06: Thresholds

The run fails when any of the following occurs:

- One or more functional assertions fail.
- Any measured request returns HTTP 5xx.
- Global or flow-specific p95 exceeds 2,000 ms.
- Global or flow-specific p99 exceeds 3,000 ms.
- The application stops responding or restarts during the run.
- HikariCP or PostgreSQL reports connection exhaustion or repeated connection acquisition failure.
- Vaadin displays an offline/reconnect failure in the browser smoke scenario.
- A decision or password email cannot be accepted by Mailpit for an expected successful email flow.

Thresholds must be configurable per run. Defaults in this specification remain the baseline contract.

### PERF-07: Health verification

Before load:

- Wait for Spring Boot `/actuator/health` to report ready.
- Verify PostgreSQL accepts connections.
- Verify Mailpit is reachable.

During and after load:

- Record application process liveness.
- Record failed HTTP requests and Flow initialization failures.
- Check Hikari and connection-pool metrics when exposed by Actuator.
- Confirm the application remains healthy after steady-state completion.

## Non-functional Requirements

- The default suite must be reproducible from a clean checkout after normal dependency installation and with Docker
  available.
- Reports must be written even when thresholds fail.
- Temporary credentials and synthetic data must never be persisted in tracked files.
- Tests must not depend on external network services other than dependency downloads and local Docker images.
- Runner configuration must avoid timing noise from report generation during measured steady state.
- The suite must document the machine/CPU/container context for result interpretation.

## Architecture

### Components

```text
Taskfile / Maven performance profile
    |
    +-- performance environment fixture
    |      +-- PostgreSQL Testcontainers-compatible container
    |      +-- Mailpit container
    |      +-- performance Spring profile
    |      +-- synthetic data seeder
    |
    +-- Gatling Java protocol scenarios
    |
    +-- Playwright Vaadin smoke scenario
    |
    +-- threshold evaluator
    |
    +-- target/performance-reports/
           +-- summary.html
           +-- summary.json
           +-- gatling/
           +-- playwright/
```

### Suggested source layout

```text
src/test/java/com/example/retailstore/performance/
  PerformanceTestLauncher.java
  fixtures/
    PerformanceDataSeeder.java
    PerformanceEnvironment.java
  scenarios/
    PublicFlowsSimulation.java
    InventoryFlowsSimulation.java
    AdministrativeFlowsSimulation.java

src/test/javascript/performance/
  vaadin-smoke.mjs
  reporting.mjs

src/test/resources/performance/
  application-performance.properties
  thresholds.json
```

This layout is a proposed shape; implementation may consolidate files if existing Vaadin or Maven tooling requires it.

## Runner Integration

Add a Maven profile named `performance` and a Taskfile command that delegates to it.

Expected commands:

```bash
task performance-test
./mvnw -Pperformance test
```

The task must:

1. Build the application classes and required frontend assets.
2. Start isolated PostgreSQL and Mailpit containers with empty fresh volumes.
3. Start Spring Boot with the `performance` profile and run database migrations.
4. Seed and verify the deterministic synthetic data set exactly once.
5. Run Gatling scenarios.
6. Run the Playwright Vaadin smoke scenario.
7. Evaluate thresholds.
8. Write final reports.
9. Stop the application and isolated containers.
10. Return a non-zero exit code on any failure.

The Maven profile must not run during the normal build. The Taskfile command is the preferred local entry point.

## Reports

Every run produces:

- `target/performance-reports/summary.html`
- `target/performance-reports/summary.json`
- Raw Gatling results under `target/performance-reports/gatling/`
- Playwright traces/screenshots for failed smoke checks under `target/performance-reports/playwright/`
- An environment metadata file containing operating system, CPU count, memory, Java version, Node version, Git revision,
  configured virtual users, ramp, duration, and workload mix

The summary must include:

- Scenario and request counts
- Throughput
- Min, mean, p50, p90, p95, p99, and max response time
- Error count and rate
- Failed assertion count
- HTTP 5xx count
- Application health and process-liveness result
- Playwright Vaadin smoke result
- Threshold pass/fail result per metric

## Data and Database Changes

No production schema change is required.

Potential implementation support:

- Performance-profile seed logic may be isolated in test fixtures.
- If permanent seed/import endpoints are required, they must be profile-scoped and unavailable outside `performance`.
- Existing domain services should be reused where practical rather than duplicating business logic in the load runner.

## API and Route Considerations

- Existing application routes and login processing remain the primary targets.
- Performance-only setup endpoints may be added only when direct UI mutation cannot isolate records safely.
- Any such endpoint must:
  - Activate only under the `performance` profile
  - Reject production, development, and test-profile activation
  - Require a performance-runner token
  - Never expose raw passwords or account password hashes
- Prefer database-side or service-layer seeding over exposing production-facing API routes.

## Security Considerations

- `ADMIN` credentials are synthetic and isolated.
- Passwords and cookies are redacted from reports.
- Performance-only endpoints and fixtures are unavailable outside the performance profile.
- The default ADMIN remains dev-profile scoped and must not be assumed by the performance runner.
- Load runs must not send real email to external providers; Mailpit is the only SMTP destination.

## Validation and Error Handling

- Fail fast if containers, Actuator readiness, or Mailpit readiness cannot be established.
- Fail the run if fixture seeding is incomplete.
- Preserve reports after setup, runtime, or threshold failures.
- Distinguish infrastructure failure, functional failure, threshold failure, and browser-smoke failure in the final status.
- Avoid retries that hide latency regressions; functional retries, if needed, must be reported separately.
- Email retry behavior may be tested explicitly but is not silently retried inside the measured approval scenario.

## Acceptance Criteria

- A single Taskfile command starts the isolated environment, runs the suite, and produces reports.
- The normal Maven build does not run performance tests.
- The ten critical flows execute with the specified workload mix.
- The suite sustains 100 virtual users after a 30-second ramp for 5 minutes.
- All p95/p99, assertion, 5xx, liveness, database, Vaadin, and Mailpit thresholds are enforced.
- Reports contain flow-level metrics and environment metadata in HTML and JSON.
- The runner returns success only when every required threshold passes.
- Synthetic data and accounts are isolated and automatically cleaned up.
- Passwords, cookies, reset tokens, and authorization headers are absent from reports.
- Playwright smoke verifies key Vaadin routes without offline/reconnect failures.
- Documentation explains how to run the suite and interpret failures.

## Implementation Steps

1. Add a dedicated `performance` Spring profile and Maven integration.
2. Add isolated PostgreSQL/Mailpit lifecycle management and readiness checks.
3. Add deterministic synthetic data seeding and teardown.
4. Implement reusable Gatling journey components and workload scheduler.
5. Add functional checks and threshold evaluation.
6. Add Playwright Vaadin smoke scenarios.
7. Generate consolidated HTML/JSON reports and environment metadata.
8. Add the Taskfile command and developer documentation.
9. Run a reduced smoke profile and then the full 100-user baseline.
10. Capture a baseline and update this specification with any measured implementation-specific adjustments.

## Testing Strategy

- Add runner-level unit tests for workload weights, threshold evaluation, redaction, and report generation.
- Add fixture integration tests against isolated PostgreSQL and Mailpit containers.
- Add a short Gatling smoke scenario to CI validation when container startup is available.
- Keep the five-minute baseline opt-in; do not include it in the default unit/integration suite.
- Verify the performance command returns a non-zero exit code for:
  - Infrastructure startup failure
  - Functional assertion failure
  - Threshold violation
  - Playwright Vaadin bootstrap failure

## Open Questions

None at specification time. Tool versions, exact Maven plugin wiring, and protocol details should be resolved during the
implementation-planning phase without changing the approved goals or thresholds.

## Implemented Baseline

The implementation uses:

- Gatling Java 3.16.1 and Gatling Maven plugin 4.22.4
- Playwright 1.63 browser smoke
- A Maven `performance` profile and Taskfile commands
- Testcontainers-managed `postgres:19-alpine` and `axllent/mailpit:v1.35`
- A test-classpath-only performance action controller protected by an authenticated session and runner token
- `MockMvcTester` for the initial application readiness check
- A consolidated `target/performance-reports/summary.json` plus `summary.html`

Commands:

```bash
task performance-test-smoke
task performance-test
task performance-test-clean
```

The full baseline completed with the approved defaults on 2026-12-13:

- 100 virtual users
- 30-second ramp
- 300-second steady state
- 33,038 requests
- 33,038 successful requests
- 0 failed requests
- 100.42 requests/second
- 275 ms p95
- 394 ms p99
- 1,811 ms maximum
- 0 Playwright console errors
- 0 Playwright page errors
- No mobile horizontal overflow

The measured baseline is environment-specific and must be compared only with runs that document equivalent OS, CPU,
memory, Java, browser, and container versions.
