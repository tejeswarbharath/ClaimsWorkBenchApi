# ClaimsWorkBenchApi

Backend service for the **ProtectYou Insurance Claims Workbench** (motor & property claims across 6 markets), built with **Spring Boot 4.2.1** and **Java 21**.

## Architecture: Multi-Module Modular Monolith

`ClaimsWorkBenchApi` is structured as a **multi-module Maven modular monolith** (`com.ceci.claimsworkbenchapi`) with strict compile-time module boundaries and a thin `api-app` Spring Boot runner module:

| Maven Module | Package | Responsibility |
| --- | --- | --- |
| `common` | `com.ceci.claimsworkbenchapi.common` | Shared cross-cutting contracts, exceptions, and OpenAPI primitives |
| `auth` | `com.ceci.claimsworkbenchapi.auth` | Authentication, login roles (`Admin`, `Contributor`), user accounts, and ownership scoping |
| `claims` | `com.ceci.claimsworkbenchapi.claims` | Claimants, policies (market/region & currency), claims, statuses, search, and exposure metrics |
| `documents` | `com.ceci.claimsworkbenchapi.documents` | `ClaimDocument` metadata in PostgreSQL and storage adapter abstraction (GCS + local/mock adapter) |
| `notifications` | `com.ceci.claimsworkbenchapi.notifications` | Kafka notification producers/consumers, transactional outbox relay, and email dispatch |
| `workflow` | `com.ceci.claimsworkbenchapi.workflow` | In-app review state machine (`Submitted` -> approvals/denial -> completion) and immutable `ClaimEvent` audit log |
| `api-app` | `com.ceci.claimsworkbenchapi` | Thin Spring Boot runner module holding `ClaimsWorkBenchApiApplication`, `application*.yml`, and Flyway migrations |

Each domain module follows a consistent internal package layout: `config`, `controller`, `dto`, `entity`, `exception`, `mapper`, `repository`, and `service`.

### Modular Monolith Trade-off
- **Why start here:** Single deployment unit, atomic PostgreSQL transactions across claims/audit events/outbox, zero inter-service network latency during initial delivery, and straightforward local development.
- **When to split later:** Extract `notifications` or `documents` into independent services only if document processing or async notification volume scales independently from core claim transactions, or if separate team ownership requires independent release cadences.

---

## Local Infrastructure (`docker-compose.yml`)

The local stack in `ClaimsWorkBenchApi/docker-compose.yml` provisions:

| Service | Purpose | Local Endpoint / Credentials |
| --- | --- | --- |
| `postgres` (`postgres:17-alpine`) | Primary relational database | `localhost:5432` / DB: `claims_workbench`, User: `claims_user`, Password: `claims_pass` |
| `kafka` (`apache/kafka:3.9.0`, KRaft) | Event streaming (single-node, no Zookeeper) | Host bootstrap: `localhost:9092` (container network: `kafka:19092`) |
| `mailpit` (`axllent/mailpit:latest`) | Local SMTP sink & email inspection UI | SMTP: `localhost:1025`, Web UI: `http://localhost:8025` |

### Start & Stop Local Dependencies

Run from inside `ClaimsWorkBenchApi/`:

```bash
docker compose up -d
```

Check container health:

```bash
docker compose ps
```

Stop containers (keep Postgres volume):

```bash
docker compose down
```

Stop containers and reset database volume:

```bash
docker compose down -v
```

> **Note for test profile (`application-test.yml`):** By default, the `test` profile connects to `jdbc:postgresql://localhost:5432/claims_workbench_test` (overridable via `TEST_DB_URL`). Create the test database once in the running Postgres container if running tests against it:
> ```bash
> docker exec -it claims-workbench-postgres psql -U claims_user -d claims_workbench -c "CREATE DATABASE claims_workbench_test;"
> ```

---

## Spring Boot Profiles & Configuration (in `api-app`)

| File | Purpose | Key Settings |
| --- | --- | --- |
| `api-app/src/main/resources/application.yml` | Base config with env var defaults | `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `ddl-auto: validate`, Flyway (`classpath:db/migration`), Actuator (`health,info`), OpenAPI paths |
| `api-app/src/main/resources/application-local.yml` | Local development (`local`) | Formatted SQL logging, `health.show-details: always`, Swagger UI enabled |
| `api-app/src/main/resources/application-test.yml` | Automated tests (`test`) | `TEST_DB_URL`, `TEST_DB_USERNAME`, `TEST_DB_PASSWORD`, Swagger UI disabled |

---

## Running & Building the API

Build all modules from `ClaimsWorkBenchApi/`:

```bash
./mvnw clean test-compile
```

Run unit and WebMvc slice tests across all modules (without requiring live Postgres):

```bash
./mvnw test "-Dtest=!ClaimsWorkBenchApiApplicationTests" "-Dsurefire.failIfNoSpecifiedTests=false"
```

Run the full test suite (requires PostgreSQL running with `claims_workbench_test` database):

```bash
./mvnw test
```

Package and run the thin `api-app` runner locally with the `local` profile:

```bash
./mvnw package -DskipTests
java -jar api-app/target/api-app-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
```

Or run via Maven on `api-app` after installing local modules:

```powershell
.\mvnw.cmd install -DskipTests
.\mvnw.cmd -pl api-app spring-boot:run "-Dspring-boot.run.profiles=local"
```

### Useful Endpoints & Error Contract
- **Actuator Health:** `http://localhost:8080/actuator/health`
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- **OpenAPI JSON:** `http://localhost:8080/v3/api-docs`
- **Reference Options:** `GET /api/meta/options` (6 markets + currencies and claim form enums), `GET /api/meta/markets/{code}`
- **Consistent Error Schema (`ApiError`):** All `4xx`/`5xx` errors return `{ timestamp, status, error, code, message, path, fieldErrors }` via `GlobalExceptionHandler`.
