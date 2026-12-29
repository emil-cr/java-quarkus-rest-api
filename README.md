# Java Quarkus REST API

Java 25, Quarkus 4.0.2.1, Gradle 9.9.4, PostgreSQL, Flyway and Kafka migration
of the sibling .NET API. Neither the .NET nor Spring Boot project is modified.
The checked-in Gradle wrapper verifies the distribution checksum.

## Docker Compose

Requires Docker with Compose v2, or a compatible Podman backend/provider.
From this directory:

```powershell
$env:POSTGRES_PASSWORD = Read-Host 'Local database password'
$env:KEYCLOAK_ADMIN_PASSWORD = Read-Host 'Local Keycloak admin password'
docker compose up --build --wait --wait-timeout 180
```

Compose starts the non-root Java image, PostgreSQL 17, Kafka 4, topic
initialization and a development Keycloak realm. Flyway applies seven
versioned migrations automatically before the API starts. Sample data contains
two projects, eleven sprints, and six stories per sprint. Sprint states depend
on the database date at first migration; active sprint stories are Completed.
Sample story text is deterministic rather than the .NET seed's random text.

| Endpoint | Purpose |
| --- | --- |
| http://localhost:8080/swagger/ | Swagger UI with bearer authentication |
| http://localhost:8080/openapi/v1.json | OpenAPI (request `Accept: application/json`) |
| http://localhost:8080/health | Anonymous application liveness |
| http://localhost:8080/ready | Anonymous database and Kafka readiness |
| http://localhost:8080/metrics | Anonymous Prometheus metrics |
| http://localhost:8081/admin/ | Keycloak administration |

Published ports bind only to localhost. Override `API_PORT`, `KEYCLOAK_PORT`,
`KAFKA_PORT`, or `DATABASE_PORT` to avoid conflicts with the sibling stacks.
Each stack has separate persistent PostgreSQL and Kafka volumes.
`docker compose down` stops the stack without deleting its data. Keep the
same PostgreSQL password when restarting: changing the variable does not
change an existing database password. Keycloak is ephemeral: recreating its
container discards local realm edits.

If Docker BuildKit cannot run on a rootless Podman backend:

```powershell
podman build --format docker -t java-quarkus-rest-api:local .
docker compose up --no-build --wait --wait-timeout 180
```

`API_IMAGE` overrides the image tag. The runtime must retain the entire
Quarkus fast-JAR directory, not only `quarkus-run.jar`.

## Authentication

Sign in to Keycloak with `admin` (or `KEYCLOAK_ADMIN_USERNAME`) and the
password provided above. In the `projects-api` realm, create a user and set a
non-temporary password. The imported development public client permits the
password grant and adds the `projects-api` audience. Obtain a token:

```powershell
$credentials = @{
    client_id = 'projects-api'
    grant_type = 'password'
    username = Read-Host 'Realm username'
    password = Read-Host 'Realm password'
}
$token = Invoke-RestMethod -Method Post `
    -Uri 'http://localhost:8081/realms/projects-api/protocol/openid-connect/token' `
    -Body $credentials
Invoke-RestMethod -Uri 'http://localhost:8080/api/v1/projects' `
    -Headers @{ Authorization = "Bearer $($token.access_token)" }
Remove-Variable credentials, token
```

All API routes require a signed JWT with the configured issuer and audience.
Documentation, liveness, readiness and metrics are anonymous. The issuer
matches Keycloak's externally advertised URL; the separate JWK URL allows
containers to retrieve keys over the internal network.

This is a local development identity setup, not production configuration.
Use HTTPS, an appropriate OAuth flow, managed secrets, and restricted
management endpoints in production. Do not commit tokens or passwords.

## Local Gradle run

Requires JDK 25. No separately installed Gradle is needed.
Start dependencies with `docker compose up -d database kafka-init keycloak`,
then set:

```powershell
$env:DATABASE_URL = 'jdbc:postgresql://localhost:5432/quarkus_rest_api'
$env:DATABASE_USERNAME = 'postgres'
$env:DATABASE_PASSWORD = $env:POSTGRES_PASSWORD
$env:AUTHORITY = 'http://localhost:8081/realms/projects-api'
$env:JWK_SET_URI = "$($env:AUTHORITY)/protocol/openid-connect/certs"
$env:AUTHENTICATION_AUDIENCE = 'projects-api'
$env:KAFKA_BOOTSTRAP_SERVERS = 'localhost:9092'
.\gradlew.bat --console=plain quarkusDev
```

Adjust host ports if overridden in Compose. Application settings are in
`src/main/resources/application.properties`. Dev Services are disabled so
local runs do not start additional databases implicitly.

Build the runnable application with:

```powershell
.\gradlew.bat --no-daemon --console=plain build
java -jar build\quarkus-app\quarkus-run.jar
```

On Linux/macOS use `bash ./gradlew` in place of `.\gradlew.bat`. The build
runs integration tests; `quarkusBuild -x test` packages without tests.

## API compatibility

- `/api/v1/projects`: CRUD using `displayName`; responses omit `createdAt`.
- `/api/v2/projects`: CRUD using `name`; responses include UTC `createdAt`.
- `/api/v1/projects/{key}/sprints`: CRUD plus `PATCH /{id}/activate` and
  `PATCH /{id}/close`.
- `/api/v1/projects/{key}/stories`: CRUD plus `PATCH /{id}/status` and
  `PATCH /{id}/sprint` (explicit `{"sprintId":null}` unassigns).
- `/api/v1/projects/{key}/sprints/{id}/stories`: list stories ordered by ID.

Keys must be five uppercase letters. Project names and per-project sprint
names are case-insensitively unique. Story names receive the `{key}: ` prefix
once, with a total limit of 200 characters. Story points are optional and must
be 1, 2, 3, 5, 8, 13 or 20. Creates return 201 and a Location header; deletes
return 204. Invalid input, missing resources and conflicts return 400, 404
and 409 respectively.

Only New sprints activate; at most one sprint per project can be Active.
Only Active sprints whose stories are all Completed can close. Stories cannot
move between sprints without unassignment or change assignments in Closed
sprints. Manual status changes follow New -> In preparation -> Ready ->
Development -> Test -> Completed. Foreign keys restrict deletion of projects
or sprints with dependent resources. Transactional project row locks serialize
API writes within each project; the database also enforces one active sprint.

## Flyway and existing .NET databases

New deployments require an empty database. Flyway baseline-on-migrate is
disabled, so non-empty databases without Flyway history fail explicitly
instead of being adopted automatically. Flyway clean is also disabled.

For cutover, back up the database, stop writes and the .NET consumer, complete
all seven .NET migrations, and compare the schema with Java migrations V1-V3.
After verifying equivalence and completed seed/data migrations, explicitly
baseline that database at Flyway version **7** using your Flyway administration
tool. This skips Java creation/seed migrations while preserving existing
data and EF history. Do not baseline a partial or incompatible schema.
No automated data transfer or destructive reset is performed.

## Kafka behavior and differences

`KAFKA_TOPIC` overrides `sprint-state-changed`; `KAFKA_CONSUMER_GROUP`
overrides `sprint-state-changed-stories`. Events use the .NET camelCase
`SprintStateChangedEvent` JSON format, with the sprint ID as Kafka key.
Activation makes sprint stories Ready, and closure makes them Closed.
Offsets commit after successful transactional database processing. On failure,
the connector logs the error, stops consumption and reports unhealthy rather
than committing/discarding the failed event. Fix the cause and restart to
redeliver it; unlike .NET's listener this is fail-stop rather than an indefinite
retry loop. Duplicate state events that find already-updated stories are no-ops.

As in .NET, Kafka publication precedes the sprint state database update.
Kafka and PostgreSQL are not atomically coordinated: publication can succeed
even if the following database transaction fails. This is not an outbox.
Do not run different implementations' consumers during cutover.

Framework validation/problem details and Swagger UI differ from .NET/Scalar.
Metrics use Quarkus/Micrometer names rather than custom .NET metric names/tags.
Aspire and the optional .NET development dashboards are not ported.

## Integration tests and CI

```powershell
.\gradlew.bat --no-daemon --console=plain test
```

`CatalogTest` uses `@QuarkusTest`, real HTTP requests, and PostgreSQL/Kafka
Testcontainers managed by a Quarkus test resource. The HTTP test port is
allocated dynamically. No external database, broker or issuer is required.
Tests use generated RSA-signed JWTs and actual JWT verification, not mocked
authentication. Missing Docker fails tests rather than skipping them.

The suite checks Flyway schema/seed application and repeat migration,
safe refusal to adopt existing databases, v1/v2 CRUD response shapes,
validation boundaries, uniqueness and restricted deletes, project scope,
story assignment/status rules, sprint/Kafka lifecycle, .NET event compatibility,
duplicate delivery and concurrent sprint activation.

GitHub CI runs Java 25 Gradle build/tests, uploads reports, builds the image,
starts Compose with ephemeral passwords and smoke-tests it. A separate
CodeQL workflow analyzes Java. Dependabot tracks Gradle, Docker and Actions.
