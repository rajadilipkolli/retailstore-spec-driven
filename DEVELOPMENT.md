# Development

## Build & Run Commands

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev # Run with dev profile
./mvnw clean package              # Production build (JAR in target/)
./mvnw test                       # Run all tests
./mvnw test -Dtest=ClassName      # Run a single test class
```

The app runs on port 8080 (configurable via `PORT` env var).

Run with the `dev` profile to create the local administrator account (`admin@retailstore.com`):
`APP_ADMIN_PASSWORD=<strong-password> ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`.
The account is created only if it does not already exist; later startups leave its credentials
unchanged. The app does not provide a default administrator password.

## Docker

To build a Docker image, run:

```bash
docker build -t my-application:latest .
```

If you use commercial components, pass the license key as a build secret:

```bash
docker build --secret id=proKey,src=$HOME/.vaadin/proKey .
```
