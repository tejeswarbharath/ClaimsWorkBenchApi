# ClaimsWorkBenchApi

Backend service for the **ProtectYou Insurance Claims Workbench** (motor & property claims across 6 markets), built with **Spring Boot 4.2.1** and **Java 21**.

## Architecture: Multi-Module Modular Monolith

`ClaimsWorkBenchApi` is structured as a **multi-module Maven modular monolith** (`com.ceci.claimsworkbenchapi`) with strict compile-time module boundaries and a thin `api-app` Spring Boot runner module:

| Maven Module | Package | Responsibility |
| --- | --- | --- |
| `common` | `com.ceci.claimsworkbenchapi.common` | Shared cross-cutting contracts, exceptions (`ApiException`, `409`/`412`/`503`), Caffeine caching, and OpenAPI primitives |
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
| `api-app/src/main/resources/application-prod.yml` | Production (`prod`, NeonDB Postgres) | Requires `DB_URL` (e.g., `jdbc:postgresql://<neon-host>/claims_workbench?sslmode=require&prepareThreshold=0`), `DB_USERNAME`, `DB_PASSWORD`, and `JWT_SECRET`; supports optional `FLYWAY_DB_URL` (direct non-pooler Neon endpoint for migrations), Option A Gmail SMTP defaults (`smtp.gmail.com:587`, TLS, `3000ms` read timeout), Neon-tuned Hikari timeouts, GCS document storage default, `seed-dummy-users: false`, Swagger UI disabled |
| `api-app/src/main/resources/application-test.yml` | Automated tests (`test`) | `TEST_DB_URL`, `TEST_DB_USERNAME`, `TEST_DB_PASSWORD`, Swagger UI disabled, Kafka/mail disabled, test JWT settings, `app.auth.seed-dummy-users: false` |

---

## Authentication, Seeded Users & API Endpoints

### Seeded Dummy Users (`DummyUserSeeder`)
When `app.auth.seed-dummy-users=true` (enabled in base and `local` profiles, disabled in `test`), startup idempotently seeds two BCrypt-hashed accounts:

| Role | Name | Email | Password | Permissions |
| --- | --- | --- | --- | --- |
| `ADMIN` (`Admin`) | Aarav Mehta | `admin@protectyou.insure` | `Admin@123` | View all claims; edit, upload documents, and approve/transition both own and Contributor claims in any status |
| `CONTRIBUTOR` (`Contributor`) | Maya Lin | `contributor@protectyou.insure` | `Contributor@123` | View all claims; edit/upload/submit only their own claims while `SUBMITTED` (view-only on Admin claims) |

### JWT Login Flow (`/api/auth/*`)
1. Authenticate via `POST /api/auth/login` (public) with `{ "email": "...", "password": "..." }` (email is trimmed and matched case-insensitively).
2. Receive `LoginResponse`: `{ accessToken, tokenType: "Bearer", expiresInSeconds, user }`.
3. Send `Authorization: Bearer <accessToken>` on protected routes (`/api/auth/me`, `/api/claims/**`).
4. Verify current profile via `GET /api/auth/me` (authenticated). Unauthenticated, invalid, or expired Bearer calls return `401 Unauthorized` with the standard `ApiError` payload.

### Shared Visibility & Role-Scoped Claims Endpoints (`/api/claims/*`)
Both `ADMIN` and `CONTRIBUTOR` users can view claims, exposure metrics, supporting documents, and audit timelines across the workbench (`GET`), while mutations enforce role and creator permissions (`ADMIN` on any claim in any status; `CONTRIBUTOR` only on their own `SUBMITTED` claims -> `403 FORBIDDEN` otherwise):

| Method & Path | Purpose | Notable Behavior / Headers |
| --- | --- | --- |
| `POST /api/claims` | Create a new claim | Validates all 25 form fields + market/currency (auto-resolving currency if omitted), saves in `SUBMITTED`, publishes `ClaimCreatedDomainEvent` for initial `ClaimEvent` audit row; returns `201 Created`, `Location`, and `ETag` |
| `GET /api/claims` | List workbench claims | Shared visibility across Admin & Contributor; supports `search`, `status`, `market`, `asset`, `adjuster`, `page`, `size` (1–100), and whitelisted `sort` fields (e.g. `createdAt,desc`, `market,asc`, `claimantName,asc`) |
| `GET /api/claims/summary` | Dashboard summary | Workbench-wide JPQL `GROUP BY` aggregation returning status counts and open liability exposure grouped by market & currency |
| `GET /api/claims/{id}` | Get claim details | Returns `ClaimDetailResponse` (`editableByCurrentUser` computed per viewer role & creator) and `ETag: "<version>"` |
| `PUT /api/claims/{id}` | Update claim details | Enforces role/status rules (`403 FORBIDDEN` for `CONTRIBUTOR` on another user's claim or outside `SUBMITTED`) and optimistic locking via `If-Match` / `version`, returning updated `ETag` |

### Optimistic Locking (`ETag` / `If-Match`)
- `POST /api/claims`, `GET /api/claims/{id}`, and `PUT /api/claims/{id}` return `ETag: "<version>"` (starting at `"0"`).
- `PUT /api/claims/{id}` requires an `If-Match` header (e.g., `If-Match: "0"`) and/or a non-negative `version` in the JSON body (if both are provided, they must match).
- Missing, blank, or non-numeric `If-Match` returns `400 BUSINESS_VALIDATION_ERROR`; a stale version or concurrent update returns `409 CONFLICT`.

### Claim Workflow & Immutable Audit Timeline (Phase 4)
Both roles can read claim timelines (`404` only if the claim ID does not exist); workflow mutations allow `ADMIN` on any claim and `CONTRIBUTOR` only on their own claim (`403 FORBIDDEN` otherwise), and enforce optional `If-Match` / body `version` optimistic locking (`409` on mismatch). `SUBMIT_TO_DIRECTOR` requires at least one uploaded supporting document (`400` otherwise):

| Method & Path | Purpose | Notable Behavior |
| --- | --- | --- |
| `POST /api/claims/{claimId}/workflow/actions` | Advance claim status | Accepts `{ action, comment?, version? }` for `SUBMIT_TO_DIRECTOR`, `DIRECTOR_APPROVE`, `DIRECTOR_REJECT`, `FINANCE_APPROVE`, `FINANCE_REJECT`, and `MARK_COMPLETE`; returns `200 OK`, updated `ETag`, `claim`, appended `event`, and `availableActions` |
| `GET /api/claims/{claimId}/events` | List immutable audit log | Returns chronological `ClaimEvent` records (`fromStatus`, `toStatus`, `workflowRoleActed`, `actorName`, `action`, `comment`, `createdAt`) |

**Workflow State Machine & Notification Triggers:**
1. **`SUBMITTED` -> `SUBMIT_TO_DIRECTOR` (`ADJUSTER`)** -> moves to `PENDING_DIRECTOR_APPROVAL` and emits `DIRECTOR_REVIEW_REQUESTED` (includes document references + `?action=director-review` link).
2. **`PENDING_DIRECTOR_APPROVAL` -> `DIRECTOR_APPROVE` / `DIRECTOR_REJECT` (`DIRECTOR`)** -> approves to `PENDING_FINANCE_APPROVAL` (`FINANCE_REVIEW_REQUESTED` with documents), or rejects with mandatory comment (`DENIED`, sets `"Director rejected the claim: <comment>"`, emits `CUSTOMER_CLAIM_DENIED`).
3. **`PENDING_FINANCE_APPROVAL` -> `FINANCE_APPROVE` / `FINANCE_REJECT` (`FINANCE`)** -> approves to `CUSTOMER_CLAIM_PENDING` (emits both `PARTNER_REPAIR_DISPATCHED` with documents and `CUSTOMER_REPAIR_IN_PROGRESS` CC'ing the Claim Adjuster), or rejects with mandatory comment (`DENIED`, sets `"Finance rejected the claim: <comment>"`, emits `CUSTOMER_CLAIM_DENIED`).
4. **`CUSTOMER_CLAIM_PENDING` -> `MARK_COMPLETE` (`PARTNER_REPAIRER`)** -> moves to `CUSTOMER_CLAIM_SUCCESSFUL` and emits `CUSTOMER_CLAIM_COMPLETED`.

- Both JPA (`@Immutable`, `@PreUpdate`/`@PreRemove`, append-only `ClaimEventRepository`) and PostgreSQL (`trg_claim_events_no_update` trigger) enforce append-only `claim_events` immutability.

### Claim Supporting Documents & Storage Adapters (Phase 4)
| Method & Path | Purpose | Notable Behavior |
| --- | --- | --- |
| `POST /api/claims/{claimId}/documents` | Upload claim document | Multipart part `"file"` (`pdf`, `png`, `jpg`, `jpeg`, `webp`, `txt`, `csv`, `doc`, `docx`, `xlsx`; max 10 MB); returns `201`, `Location`, `storageUri` (`gs://...`), and `consoleUrl` (`https://console.cloud.google.com/...`) |
| `GET /api/claims/{claimId}/documents` | List claim documents | Owner-scoped list ordered by `uploadedAt DESC` |
| `GET /api/claims/{claimId}/documents/{documentId}/download` | Download/preview bytes | Streams binary file with `Content-Disposition` (`?inline=true` for preview, `false` for download) |

- **Storage Adapters (`app.documents.storage.mode` / `DOCUMENT_STORAGE_MODE`):**
  - `local` (`LocalDocumentStorageAdapter`, default in base/`local`/`test`): writes files under `DOCUMENT_LOCAL_DIR` (`./data/claim-documents` locally) while preserving `gs://...` URI and `https://console.cloud.google.com/...` metadata in `claim_documents`.
  - `gcs` (`GcsDocumentStorageAdapter`, default in `prod`): uploads/downloads via GCS JSON API using `DOCUMENT_GCS_BUCKET` and `DOCUMENT_GCS_PREFIX`, with automatic Service Account JWT OAuth2 token rotation (`DOCUMENT_GCS_CREDENTIALS_JSON` or `DOCUMENT_GCS_CREDENTIALS_FILE` / `GOOGLE_APPLICATION_CREDENTIALS`) or static `DOCUMENT_GCS_ACCESS_TOKEN`.

### Kafka, Mailpit & Real SMTP Notifications (with MIME Document Attachments)
- Every workflow email (`DIRECTOR_REVIEW_REQUESTED`, `FINANCE_REVIEW_REQUESTED`, `CUSTOMER_CLAIM_DENIED`, `PARTNER_REPAIR_DISPATCHED`, `CUSTOMER_REPAIR_IN_PROGRESS` CC'ing Adjuster, and `CUSTOMER_CLAIM_COMPLETED`) loads stored claim documents via `ClaimAttachmentLoader` and attaches the actual file bytes as `MimeMessage` attachments alongside storage URIs and review links.
- When `app.notifications.kafka.enabled=true` (enabled in `local` profile), `ClaimWorkflowService` writes notifications atomically into `transactional_outbox` (`OutboxClaimNotificationPublisher`) inside the workflow transaction, and `OutboxRelayService` relays due rows to `claims.notifications` via `KafkaClaimNotificationProducer` (`localhost:9092`), while `ClaimNotificationConsumer` deduplicates via `processed_events` and dispatches emails through `EmailDispatchService` (`JavaMailSender` -> Mailpit `localhost:1025`, Web UI at `http://localhost:8025` by default). Exhausted or invalid Kafka records route to `claims.notifications.dlt` via `DefaultErrorHandler` + `DeadLetterPublishingRecoverer`.
- **Sending to Real Email Inboxes:**
  - **Brevo HTTP v3 API (`brevo` over HTTPS 443 — default in `prod`, works on Render Free tier):** Set `NOTIFICATIONS_MAIL_ENABLED=true`, `NOTIFICATIONS_MAIL_PROVIDER=brevo`, `BREVO_API_KEY`, and `BREVO_SENDER_EMAIL` (verified sender in Brevo -> Senders). Delivers plain text, CC Adjuster, Reply-To, and Base64-encoded claim document attachments via `https://api.brevo.com/v3/smtp/email`.
  - **Gmail REST API (`gmail-api` over HTTPS 443):** Set `NOTIFICATIONS_MAIL_PROVIDER=gmail-api`, `GMAIL_API_CLIENT_ID`, `GMAIL_API_CLIENT_SECRET`, and `GMAIL_API_REFRESH_TOKEN`.
  - **SMTP (`smtp`, default in `local`):** Override `MAIL_HOST=smtp.gmail.com`, `MAIL_PORT=587`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_SMTP_AUTH=true`, `MAIL_SMTP_STARTTLS=true`, `MAIL_SMTP_STARTTLS_REQUIRED=true`, `MAIL_SMTP_READ_TIMEOUT_MS=3000`.
- When Kafka is disabled (`app.notifications.kafka.enabled=false`, default in `test`/`prod` unless overridden), notifications either stay in-process (`LoggingClaimNotificationPublisher` when `outbox.enabled=false`) or relay directly through `EmailDispatchService` (dry-run logging when `NOTIFICATIONS_MAIL_ENABLED=false`).

---

## High-Concurrency, Outbox, Resilience4j & Caching (Phase 5)

| Layer | Implementation Details |
| --- | --- |
| **Database & Pool Tuning (`V3`, HikariCP, Virtual Threads)** | Flyway `V3__outbox_and_idempotency.sql` adds `transactional_outbox` and `processed_events`. Spring virtual threads (`spring.threads.virtual.enabled=true`), Tomcat queue/connection limits, and profile-tuned HikariCP pools (`30` base / `15` local / `10` NeonDB `prod`) pair with explicit `TransactionOperations` boundaries so document upload/download I/O and SMTP calls never hold DB connections. Failed metadata commits trigger compensating object deletion. |
| **Optimistic Concurrency (`ETag` / `If-Match`)** | JPA `@Version` + HTTP `If-Match` validation detect concurrent edits cleanly (`409 CONFLICT` / `412 PRECONDITION_FAILED` supported via `GlobalExceptionHandler`). |
| **Transactional Outbox & Idempotent Consumer** | `OutboxClaimNotificationPublisher` records events inside the state-transition DB transaction; `@Scheduled OutboxRelayService` claims batches with `FOR UPDATE SKIP LOCKED`, backs off exponentially (`initialBackoffMs` -> `maxBackoffMs`), moves exhausted events to `DEAD_LETTER`, and increments Micrometer counters (`claims.notifications.outbox.*`). `ClaimNotificationConsumer` deduplicates `eventId` PKs against `ProcessedEventRepository` while running SMTP dispatch outside DB transactions, and Spring Kafka `DefaultErrorHandler` retries transient failures before routing to `claims.notifications.dlt` (`claims.notifications.consumer.*`). |
| **Resilience4j (`2.4.0`) & Client Timeouts** | `documentStorage` and `emailDispatch` are wrapped in Resilience4j `Bulkhead` + `CircuitBreaker` instances configured in `application*.yml`. `GcsDocumentStorageAdapter` enforces `gcs-connect-timeout-ms` / `gcs-read-timeout-ms` (`JdkClientHttpRequestFactory`) and `ClaimDocumentService` fails fast with HTTP `503 SERVICE_UNAVAILABLE` (`ServiceUnavailableException`). `JavaMailSender` sets SMTP `connectiontimeout`/`timeout`/`writetimeout` and `EmailDispatchService` emits `EmailDispatchTransientException` (`CIRCUIT_OPEN` / `BULKHEAD_FULL`) so callers defer/retry instead of hanging threads. |
| **Owner-Scoped Caffeine Caching (`app.cache.*`)** | `CacheConfig` registers bounded TTL `CaffeineCache`s (`claims::detail`, `claims::summary`, `claims::list`, `documents::list`, `workflow::events`) monitored via `CaffeineCacheMetrics`. `@Cacheable` read delegates (`ClaimReadCacheService`, `DocumentReadCacheService`, `WorkflowReadCacheService`) use typed `OwnerScopedCacheKey`s (`ownerUserId` required), and `OwnerScopedCacheEvictor` evicts only the mutating owner's entries after commit on claim create/update, workflow transition, and document upload. |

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

Run unit, WebMvc slice, caching, and multi-threaded concurrency stress tests across all modules (without requiring live Postgres; use `.\mvnw.cmd` on Windows):

```bash
./mvnw test "-Dtest=!ClaimsWorkBenchApiApplicationTests" "-Dsurefire.failIfNoSpecifiedTests=false"
```

Multi-threaded concurrency verification suites (`ExecutorService` + `CountDownLatch`) cover:
- `ClaimConcurrencyTest` & `ClaimWorkflowConcurrencyTest`: parallel stale `ETag` claim edits and simultaneous workflow transitions (`1` winner, all others `409` / rejected with single audit & notification).
- `NotificationConcurrencyTest`: parallel outbox relays claiming disjoint batches without duplicate sends, plus parallel duplicate `eventId` deliveries handling PK races cleanly.
- `ClaimConcurrencyTest.concurrentCachedReadsAndMutationsAcrossTwoOwnersNeverLeakOrStaleState`: concurrent reads + updates across two users against Spring Caffeine caches with zero cross-owner leakage.

Run the full test suite including `ClaimsWorkBenchApiApplicationTests` (requires PostgreSQL running with `claims_workbench_test` database):

```bash
./mvnw test
```

Run the packaged `api-app` locally with the `local` profile:

```bash
java -jar api-app/target/api-app-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
```

Or run via Maven on `api-app` (also building all sibling modules cleanly):

```powershell
.\mvnw.cmd install -DskipTests
.\mvnw.cmd -pl api-app -am spring-boot:run "-Dspring-boot.run.profiles=local"
```

### Useful Endpoints & Error Contract
- **Actuator Health:** `http://localhost:8080/actuator/health`
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- **OpenAPI JSON:** `http://localhost:8080/v3/api-docs`
- **Public Auth & Metadata:** `POST /api/auth/login`, `GET /api/meta/options` (6 markets + currencies and claim form enums), `GET /api/meta/markets/{code}`
- **Consistent Error Schema (`ApiError`):** All `4xx`/`5xx` errors return `{ timestamp, status, error, code, message, path, fieldErrors }` via `GlobalExceptionHandler`.
