# Development

## Build & Run Commands

```bash
./mvnw                            # Run in dev mode (default goal: spring-boot:run)
./mvnw clean package              # Production build (JAR in target/)
./mvnw test                       # Run all tests
./mvnw test -Dtest=ClassName      # Run a single test class
```

The app runs on port 8080 (configurable via `PORT` env var).

The Maven Spring Boot plugin activates the `dev` profile by default. Set `APP_ADMIN_PASSWORD`
to a strong password before starting the app to create the local administrator account
(`admin@retailstore.com`). The account is created only if it does not already exist; later
startups leave its credentials unchanged. The app does not provide a default administrator
password.

## Docker

To build a Docker image, run:

```bash
docker build -t my-application:latest .
```

If you use commercial components, pass the license key as a build secret:

```bash
docker build --secret id=proKey,src=$HOME/.vaadin/proKey .
```
