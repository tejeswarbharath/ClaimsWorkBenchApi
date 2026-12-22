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
| `api-app/src/main/resources/application.yml` | Base config with env var defaults | `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `ddl-auto: validate`, Flyway (`classpath:db/migration`), `app.security.jwt.*` (`JWT_SECRET`, `JWT_EXPIRATION_MINUTES`, `JWT_ISSUER`), `app.cors.allowed-origins`, `app.auth.seed-dummy-users: true`, Actuator (`health,info`), OpenAPI paths |
| `api-app/src/main/resources/application-local.yml` | Local development (`local`) | Formatted SQL logging, `health.show-details: always`, Swagger UI enabled, local CORS (`localhost:4200`, `127.0.0.1:4200`), `app.auth.seed-dummy-users: true` |
| `api-app/src/main/resources/application-test.yml` | Automated tests (`test`) | `TEST_DB_URL`, `TEST_DB_USERNAME`, `TEST_DB_PASSWORD`, Swagger UI disabled, test JWT settings, `app.auth.seed-dummy-users: false` |

---

## Authentication, Seeded Users & Claims API (Phase 2)

### Seeded Dummy Users (`DummyUserSeeder`)
When `app.auth.seed-dummy-users=true` (enabled in base and `local` profiles, disabled in `test`), startup idempotently seeds two BCrypt-hashed accounts:

| Role | Name | Email | Password | Permissions |
| --- | --- | --- | --- | --- |
| `ADMIN` (`Admin`) | Aarav Mehta | `admin@protectyou.insure` | `Admin@123` | Can edit their own claims in any status |
| `CONTRIBUTOR` (`Contributor`) | Maya Lin | `contributor@protectyou.insure` | `Contributor@123` | Can edit their own claims only while in `SUBMITTED` status |

### JWT Login Flow (`/api/auth/*`)
1. Authenticate via `POST /api/auth/login` (public) with `{ "email": "...", "password": "..." }` (email is trimmed and matched case-insensitively).
2. Receive `LoginResponse`: `{ accessToken, tokenType: "Bearer", expiresInSeconds, user }`.
3. Send `Authorization: Bearer <accessToken>` on protected routes (`/api/auth/me`, `/api/claims/**`).
4. Verify current profile via `GET /api/auth/me` (authenticated). Unauthenticated, invalid, or expired Bearer calls return `401 Unauthorized` with the standard `ApiError` payload.

### Owner-Scoped Claims Endpoints (`/api/claims/*`)
All `/api/claims/**` endpoints strictly scope data to `ownerUserId == currentUser.id()` (accessing another user's claim returns `404 RESOURCE_NOT_FOUND`):

| Method & Path | Purpose | Notable Behavior / Headers |
| --- | --- | --- |
| `POST /api/claims` | Create a new claim | Validates all 25 form fields + market/currency (auto-resolving currency if omitted), saves in `SUBMITTED`, publishes `ClaimCreatedDomainEvent` for initial `ClaimEvent` audit row; returns `201 Created`, `Location`, and `ETag` |
| `GET /api/claims` | List owner's claims | Supports `search`, `status`, `market`, `asset`, `adjuster`, `page`, `size` (1–100), and whitelisted `sort` fields (e.g. `createdAt,desc`, `market,asc`, `claimantName,asc`) |
| `GET /api/claims/summary` | Dashboard summary | Scoped JPQL `GROUP BY` aggregation returning status counts and open liability exposure grouped by market & currency |
| `GET /api/claims/{id}` | Get claim details | Returns `ClaimDetailResponse` and `ETag: "<version>"` |
| `PUT /api/claims/{id}` | Update claim details | Enforces role/status rules (`403 FORBIDDEN` for `CONTRIBUTOR` outside `SUBMITTED`) and optimistic locking via `If-Match` / `version`, returning updated `ETag` |

### Optimistic Locking (`ETag` / `If-Match`)
- `POST /api/claims`, `GET /api/claims/{id}`, and `PUT /api/claims/{id}` return `ETag: "<version>"` (starting at `"0"`).
- `PUT /api/claims/{id}` requires an `If-Match` header (e.g., `If-Match: "0"`) and/or a non-negative `version` in the JSON body (if both are provided, they must match).
- Missing, blank, or non-numeric `If-Match` returns `400 BUSINESS_VALIDATION_ERROR`; a stale version or concurrent update returns `409 CONFLICT`.

---

## Running & Building the API

Build and package all 8 Maven reactor modules from `ClaimsWorkBenchApi/`:

```bash
./mvnw clean package -DskipTests
```

Compile all modules including tests:

```bash
./mvnw clean test-compile
```

Run unit and WebMvc slice tests across all modules (without requiring live Postgres; use `.\mvnw.cmd` on Windows):

```bash
./mvnw test "-Dtest=!ClaimsWorkBenchApiApplicationTests" "-Dsurefire.failIfNoSpecifiedTests=false"
```

Run the full test suite including `ClaimsWorkBenchApiApplicationTests` (requires PostgreSQL running with `claims_workbench_test` database):

```bash
./mvnw test
```

Run the packaged `api-app` locally with the `local` profile:

```bash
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
- **Public Auth & Metadata:** `POST /api/auth/login`, `GET /api/meta/options` (6 markets + currencies and claim form enums), `GET /api/meta/markets/{code}`
- **Consistent Error Schema (`ApiError`):** All `4xx`/`5xx` errors return `{ timestamp, status, error, code, message, path, fieldErrors }` via `GlobalExceptionHandler`.
