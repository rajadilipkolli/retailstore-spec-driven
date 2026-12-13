# Development

## Build & Run Commands

```bash
export APP_ADMIN_PASSWORD='<strong-password>'             # Required for each dev startup
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev       # Run with dev profile
./mvnw clean package              # Production build (JAR in target/)
./mvnw test                       # Run all tests
./mvnw test -Dtest=ClassName      # Run a single test class
```

The app runs on port 8080 (configurable via `PORT` env var).

Run with the `dev` profile to create the local administrator account (`admin@retailstore.com`):
`APP_ADMIN_PASSWORD=<strong-password> ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`.
Provide `APP_ADMIN_PASSWORD` on every dev startup. The configured password is used only when
the account is first created. Development bootstrap does not apply a new environment value to an
existing account. To change an existing account's password, use the account recovery flow or
update the account explicitly.

## Docker

To build a Docker image, run:

```bash
docker build -t my-application:latest .
```

If you use commercial components, pass the license key as a build secret:

```bash
docker build --secret id=proKey,src=$HOME/.vaadin/proKey .
```
