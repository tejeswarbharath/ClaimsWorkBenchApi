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

## Local Infrastructure (`docker-compose.yml` + Local PostgreSQL)

The local Docker stack in `ClaimsWorkBenchApi/docker-compose.yml` provisions Kafka and Mailpit, while PostgreSQL runs natively on your machine (managed via pgAdmin) locally and on **NeonDB** in production:

| Dependency | Purpose | Local Endpoint / Credentials |
| --- | --- | --- |
| Local PostgreSQL (pgAdmin) | Primary relational database | `localhost:5432` / DB: `claims_workbench` (default user: `claims_user`, password: `claims_pass`; override via `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`) |
| `kafka` (`apache/kafka:3.8.0`, KRaft) | Event streaming (single-node, no Zookeeper) | Host bootstrap: `localhost:9092` |
| `mailpit` (`axllent/mailpit:latest`) | Local SMTP sink & email inspection UI | SMTP: `localhost:1025`, Web UI: `http://localhost:8025` |

### Start & Stop Local Docker Services (Kafka & Mailpit)

Run from inside `ClaimsWorkBenchApi/`:

```bash
docker compose up -d
```

Check container status:

```bash
docker compose ps
```

Stop containers:

```bash
docker compose down
```

> **Note for local PostgreSQL (pgAdmin) & test profile (`application-test.yml`):** Create `claims_workbench` (and `claims_workbench_test` if running `ClaimsWorkBenchApiApplicationTests`) in your local PostgreSQL instance via pgAdmin or `psql`. If you use a different role such as `postgres` instead of `claims_user`, export `DB_USERNAME` / `DB_PASSWORD` (and `TEST_DB_USERNAME` / `TEST_DB_PASSWORD` for full integration tests).

---

## Spring Boot Profiles & Configuration (in `api-app`)

| File | Purpose | Key Settings |
| --- | --- | --- |
| `api-app/src/main/resources/application.yml` | Base config with env var defaults | `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `ddl-auto: validate`, Flyway (`classpath:db/migration`), `app.security.jwt.*` (`JWT_SECRET`, `JWT_EXPIRATION_MINUTES`, `JWT_ISSUER`), `app.cors.allowed-origins`, `app.auth.seed-dummy-users: true`, Actuator (`health,info`), OpenAPI paths |
| `api-app/src/main/resources/application-local.yml` | Local development (`local`) | Connects to local PostgreSQL (`localhost:5432/claims_workbench`), local Kafka (`localhost:9092`), Mailpit (`localhost:1025`), local document storage, Swagger UI enabled, local CORS (`localhost:4200`, `127.0.0.1:4200`), `app.auth.seed-dummy-users: true` |
| `api-app/src/main/resources/application-prod.yml` | Production (`prod`, NeonDB Postgres) | Requires `DB_URL` (e.g., `jdbc:postgresql://<neon-host>/claims_workbench?sslmode=require&prepareThreshold=0`), `DB_USERNAME`, `DB_PASSWORD`, and `JWT_SECRET`; supports optional `FLYWAY_DB_URL` (direct non-pooler Neon endpoint for migrations), Neon-tuned Hikari timeouts, GCS document storage default, `seed-dummy-users: false`, Swagger UI disabled |
| `api-app/src/main/resources/application-test.yml` | Automated tests (`test`) | `TEST_DB_URL`, `TEST_DB_USERNAME`, `TEST_DB_PASSWORD`, Swagger UI disabled, Kafka/mail disabled, test JWT settings, `app.auth.seed-dummy-users: false` |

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
