# Development

## Build & Run Commands

```bash
export APP_ADMIN_PASSWORD='<strong-password>'             # Required for each dev startup
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev       # Run with dev profile
./mvnw clean package              # Production build (JAR in target/)
./mvnw test                       # Run all tests
./mvnw test -Dtest=ClassName      # Run a single test class
task performance-test              # Verify the isolated performance environment and seed
task performance-test-clean        # Run the full baseline from a clean build
task performance-test-smoke        # Run a short 10-user performance smoke
```

The app runs on port 8080 (configurable via `PORT` env var).

Run with the `dev` profile to create the local administrator account (`admin@retailstore.com`):
`APP_ADMIN_PASSWORD=<strong-password> ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`.
Provide `APP_ADMIN_PASSWORD` on every dev startup. The configured password is used only when
the account is first created. Development bootstrap does not apply a new environment value to an
existing account. To change an existing account's password, use the account recovery flow or
update the account explicitly.

Performance environment verification is opt-in and uses fresh PostgreSQL and Mailpit containers. It applies the
`performance` Spring profile, runs migrations against an empty database, seeds deterministic synthetic records once,
verifies readiness and seed counts, and relies on Testcontainers teardown to remove the isolated environment. It is not
part of the default test suite.
The same profile now runs a Gatling protocol smoke covering the public login shell and authenticated dashboard, applies
the Step 2 p95/p99 assertions, and writes `target/performance-reports/summary.json` plus `summary.html`.
It also runs the Playwright Vaadin smoke and writes screenshots, trace data, and browser results below
`target/performance-reports/playwright/`. Install the Chromium browser with `npx playwright install chromium` before
running the performance task on a new machine.

## Docker

To build a Docker image, run:

```bash
docker build -t my-application:latest .
```

If you use commercial components, pass the license key as a build secret:

```bash
docker build --secret id=proKey,src=$HOME/.vaadin/proKey .
```
