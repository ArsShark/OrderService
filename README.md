# Order Service

[![CI](https://github.com/ArsShark/OrderService/actions/workflows/ci.yml/badge.svg)](https://github.com/ArsShark/OrderService/actions/workflows/ci.yml)

Order management microservice of the course e-commerce application
(Innowise Java Advanced). Part of a system with Authentication Service,
API Gateway, User Service and Payment Service.

> Work in progress: the database schema, the DAO layer, the service layer, the REST API with the
> security, the tests, the container setup and the CI pipeline are done (JACAG-12 to JACAG-18),
> and so is the Kafka consumer of the payment events (JACAG-24).

## Stack

- Java 21, Spring Boot 4.1.1 (Spring MVC, Spring Data JPA)
- PostgreSQL 18 with Liquibase migrations
- Log4j2 (SLF4J API in the code)
- Apache Kafka 4 (KRaft, Spring for Apache Kafka): the consumer of the payment events, JSON
- Bean Validation, MapStruct, Resilience4j (core module, circuit breaker)
- JUnit 5, Mockito, Testcontainers, WireMock
- Docker, GitHub Actions, SonarQube Cloud

## Requirements

- JDK 21
- Docker (the tests, the local PostgreSQL, the local Kafka and the container setup)
- Maven Wrapper is included in the project

## Configuration

The profile `local` is the default (`spring.profiles.default`); the container sets
`SPRING_PROFILES_ACTIVE=docker`. Environment variables override every default.

| Variable | Default | Meaning |
|---|---|---|
| `DB_USERNAME` | none, required | database user |
| `DB_PASSWORD` | none, required | database password |
| `DB_HOST` | `localhost` | database host |
| `DB_PORT` | `5435` | database port |
| `DB_NAME` | `order_service_db` | database name |
| `SERVER_PORT` | `8083` | HTTP port |
| `LOG_DIR` | `logs` | folder of the log files |
| `INTERNAL_API_KEY` | none, required | shared key of the internal endpoints of the other services; an empty value stops the startup |
| `USER_SERVICE_URI` | `http://localhost:8082` | internal address of the User Service (never the API Gateway) |
| `AUTH_JWKS_URI` | `http://localhost:8081/.well-known/jwks.json` | internal address of the key set of the Authentication Service (never the API Gateway) |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | address of the Kafka broker |
| `REDIS_HOST`, `REDIS_PORT` | `localhost`, `6379` (`redis`, `6379` in the `docker` profile) | the Redis of the cache of the user profiles |
| `CACHE_USERS_TTL` | `10m` | how long a user profile stays in the cache |
| `JWT_ISSUER` | `authentication-service` | the issuer that a token must have; the same value as in the Authentication Service |

The circuit breaker of the calls to the User Service is configured with
`app.user-service.circuit-breaker.*`; the defaults are a window of 10 calls, at least 5 calls
before the rate is judged, 50 percent failures to open, 10 seconds open, 3 probes. The timeouts
are `app.user-service.connect-timeout` (2 s) and `app.user-service.read-timeout` (5 s).

Credentials are never stored in the repository.

### Spring profiles

| Setting | `local` (default) | `docker` |
|---|---|---|
| database | `localhost:5435` | `postgres:5432` (the service name of the Compose file) |
| `AUTH_JWKS_URI` | `http://localhost:8081/.well-known/jwks.json` | `http://authentication-service:8081/.well-known/jwks.json` |
| `USER_SERVICE_URI` | `http://localhost:8082` | `http://user-service:8082` |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | `kafka:19092` |

The profile files hold only these connection defaults. The base `application.yml` has no URL,
host or port, and no profile file holds a credential (`SpringProfilesTest` checks it). The
defaults of the `docker` profile are the service names of the Compose file of the whole system;
the Compose file of this repository overrides the two addresses, see below.

## Health probes

The service exposes the two probes of Kubernetes (Spring Boot Actuator) on the application
port. They need no token, because the kubelet has none, and they answer only
`{"status":"UP"}` or a failure, never details.

| Path | 200 when | A failure means | Used for |
|------|----------|-----------------|----------|
| `GET /actuator/health/liveness` | the application itself is not broken | restart the container | `livenessProbe`, `startupProbe` |
| `GET /actuator/health/readiness` | the application accepts traffic **and** PostgreSQL answers | send no requests here | `readinessProbe` |

- **Liveness never looks at a store.** An outage of PostgreSQL must not restart the pods: a
  restart would not repair it.
- **Readiness includes PostgreSQL**, because the service cannot answer without it. Redis is not part of it either (the cache fails open). The User Service is not part of it (an order is returned without its owner when the User Service is down, behind the circuit breaker), and neither is Kafka (the listener reconnects by itself, and the consumer of the events is idempotent).
- Only these two paths are open (`GET` only). Every other path of Actuator, `/actuator/health`
  included, is not exposed and is denied by the security chain like any unknown path. The
  Gateway does not route `/actuator`.
- The health check of a store has no timeout of its own: when the store hangs, the call hangs
  until the connection fails. In Kubernetes the `timeoutSeconds` of the probe ends it (the pod
  becomes not ready), but the thread that served the call stays blocked until then.

## Run locally

Start PostgreSQL (port 5435, because 5432 may be taken by a native installation):

```powershell
docker run -d --name order-service-db -e POSTGRES_DB=order_service_db `
  -e POSTGRES_USER=$env:DB_USERNAME -e POSTGRES_PASSWORD=$env:DB_PASSWORD `
  -p 5435:5432 postgres:18
```

Then run the application. The variables live only in the current PowerShell tab:

```powershell
$env:DB_USERNAME = "order_user"
$env:DB_PASSWORD = "<your password>"
$env:INTERNAL_API_KEY = "<the same key as in the User Service>"
.\mvnw spring-boot:run
```

The application also connects to Kafka at `localhost:9092`. The Compose file of the
[Payment Service](https://github.com/ArsShark/PaymentService) starts a broker there
(`docker compose up -d kafka`). Without a broker the application still starts and the REST API
works, but the log shows connection warnings and no payment event is read.

Every endpoint needs an access token, so the Authentication Service (port 8081) must be
running: the service reads its key set on the first request with a token. The orders also need
the User Service (port 8082) to show the owner; without it an order is still returned, with
`userInfoAvailable = false`. A Redis (port 6379) holds the cache of the owners; without it the
cache is skipped (it fails open) and every read asks the User Service.

## Run with Docker

`docker-compose.yml` starts the application, its own PostgreSQL 18 and a Kafka broker. Only port
8083 is published; the database and Kafka ports are not.

```powershell
Copy-Item .env.example .env
# edit .env: set DB_PASSWORD and INTERNAL_API_KEY
docker compose up --build
```

`.env` is ignored by Git and by the Docker build context; `.env.example` has placeholders. The
required values use the form `${VAR:?message}`, so a missing `DB_USERNAME`, `DB_PASSWORD` or
`INTERNAL_API_KEY` stops `docker compose` with a clear message instead of starting a broken
service. Variables set in the shell win over `.env`.

| Variable | Default in the Compose file | Meaning |
|---|---|---|
| `DB_USERNAME`, `DB_PASSWORD` | none, required | user and password of the database (the same values create the PostgreSQL user) |
| `DB_NAME` | `order_service_db` | database name |
| `INTERNAL_API_KEY` | none, required | the key that the service sends to the User Service (header `X-Internal-Key`); the same value as in the User Service. The Order Service has no internal endpoints of its own |
| `JWT_ISSUER` | `authentication-service` | the issuer of the tokens; the same value as in the Authentication Service |
| `AUTH_JWKS_URI` | `http://host.docker.internal:8081/.well-known/jwks.json` | the key set of the Authentication Service |
| `USER_SERVICE_URI` | `http://host.docker.internal:8082` | the User Service |
| `CACHE_USERS_TTL` | `10m` | how long a user profile stays in the Redis cache (the Redis is the service `redis` of this file) |

The application connects to the broker when it starts, so the broker is in this file and the
application waits until it is healthy. The Payment Service is not part of this file, so nothing
writes payment events here; use it to see that the application starts. The application declares
the topics `payment-events` and `payment-events.DLT` itself, so the broker has them after the
start. Kafka has no volume: `docker compose down` removes its data.

This file does not contain the other services. The Authentication Service (8081) and the User
Service (8082) are expected on the host, for example started with their own Compose files, and
the container reaches them through `host.docker.internal` (`extra_hosts: host-gateway`). The
service starts without them: the key set is read on the first request with a token, the User
Service on the first order. The whole system (gateway, all services, all databases) is started
from the [Infrastructure](https://github.com/ArsShark/Infrastructure) repository.

The image is built in two stages (JDK with the Maven Wrapper and a BuildKit cache, then a JRE
image). The tests are not run during the image build, CI runs them. The application runs as the
non-root user `app`, writes its log to `/app/logs/order-service.log` (the volume `app-logs`) and
receives SIGTERM as PID 1, so `docker stop` shuts Spring down gracefully. No secret is in the
image: the database password and the internal key are read only when the application starts.

```powershell
docker build -t order-service:dev .
docker compose down        # stops the containers and keeps the data
docker compose down -v     # also deletes the database volume
```

### Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `DB_PASSWORD is required, see .env.example` | `.env` is missing or the value is empty. Copy `.env.example` to `.env`. |
| Authentication errors of PostgreSQL after changing `DB_PASSWORD` | PostgreSQL reads the password only when the volume is empty. `docker compose down -v` deletes the data and starts again. |
| Every request with a token is 401 and the log has `A token could not be verified` | The container cannot reach the key set. Check that the Authentication Service answers on `localhost:8081`, that `AUTH_JWKS_URI` is right, that `JWT_ISSUER` equals the one of the Authentication Service, and that the Windows firewall does not block the Java process of the Authentication Service. |
| Orders come back with `userInfoAvailable = false` | The User Service is not reachable at `USER_SERVICE_URI`, or its `INTERNAL_API_KEY` differs (the log says `refused the internal key`). |
| `port is already allocated` for 8083 | The service is running from the IDE. Stop it. |
| `Connection to node -1 ... could not be established` in the log | Kafka is not running at `KAFKA_BOOTSTRAP_SERVERS`. Start the broker of the Payment Service (local run) or use the Compose file (the broker is in it). The REST API works meanwhile. |
| `UNKNOWN_TOPIC_OR_PARTITION` for `payment-events` in a warning every second | The topic does not exist: the broker was not reachable when the application started (so it could not create the topics) or it was recreated without a volume. Restart the application. |

## Database schema

Liquibase creates the schema on startup (`src/main/resources/db/changelog`).

- `items`: `id`, `name`, `price`, `deleted` (soft delete). Managed by an admin.
- `orders`: `id`, `user_id`, `status`, `total_price`, `deleted` (soft delete),
  `version` (optimistic locking).
  `user_id` is a plain value: the user lives in the User Service.
- `order_items`: `id`, `order_id`, `item_id`, `quantity`, `unit_price`. `unit_price` is a copy of
  the price at the moment of the order, so a price change does not change old orders.

Every table also has `created_at` and `updated_at` (JPA Auditing, time from the application clock).
Order statuses: `PENDING`, `PAID`, `PAYMENT_FAILED`, `CANCELLED`.

## Data access (DAO layer)

- `OrderRepository` extends the marker `Repository`, not `JpaRepository`, and exposes only
  `saveAndFlush`, `findById`, `findAll(Specification, Pageable)` and `findAllByUserId`. There is
  no `delete`: an order is deleted softly with `Order.markDeleted()`.
- Deleted orders are hidden by `@SQLRestriction("deleted = false")` on the entity, so every query
  (and the count query of a page) skips them. Items are not hidden this way: the lines of old
  orders must still see them.
- `OrderSpecifications` builds the filter of the order list: creation date range
  (`created_at >= from AND created_at < before`, half-open), statuses, owner. A filter that is not
  set does not appear in the query.
- `@Version` on `Order`: saving an order that somebody else changed meanwhile fails with an
  optimistic locking exception instead of overwriting the other change.
- `hibernate.default_batch_fetch_size: 50` loads the lines and items of a whole page of orders in
  a few queries instead of one query per order (N+1). `QueryCountIntegrationTest` guards it.

## Service layer

Three beans, so that an HTTP call never holds a database connection:

```
OrderFacade            no transaction; the entry point of the controllers
  |- OrderService      @Transactional (read-only by default); the database only
  `- UserInfoResolver  never throws because of the User Service
       `- UserProfileCache   Redis (@Cacheable) in front of the circuit breaker and the client
```

`OrderFacade` first lets `OrderService` do its work and commit, then asks for the owner of the
order by the `user_id` of the order (`GET /internal/users/{id}` of the User Service), so a
changed email of the user does not matter. Every answer except the deletion has the owner: `user` and
`userInfoAvailable`.

| Situation | `user` | `userInfoAvailable` |
|---|---|---|
| the profile is found | the profile (`id`, `name`, `surname`, `email`) | `true` |
| nobody has this id (404) | `null` | `true` |
| the User Service cannot answer (down, slow, refused key, open breaker) | `null` | `false` |

An order that is saved stays saved and is returned complete; a failed lookup does not become an
error, because an error would invite the client to send the same `POST` again.

- **Prices.** The client sends item ids and quantities only. The unit price is copied from the
  catalog into the line (a snapshot), the total is calculated by the server. A later price change
  does not change an existing order until its lines are replaced; replacing the lines copies the
  current prices again, also for lines the client did not touch.
- **Replacing lines.** The line of an item that stays is updated in place; only lines of other
  items are removed and added. Hibernate runs inserts before deletes, so deleting and adding the
  line of the same item in one flush would break `UNIQUE (order_id, item_id)`.
- **Ownership.** `OrderService` works with a `Caller` (user id, admin flag). An order of
  somebody else is the same "not found" as a missing one. A `PAID` order cannot be edited or
  cancelled; only an admin deletes it.
- **Status transitions** are methods of `Order` (`cancel`, `markPaid`, `markPaymentFailed`); the
  status has no setter.
- **Row lock.** Every write loads the order with `SELECT ... FOR UPDATE`. A change of the lines
  alone does not touch the row of the order (the collection is the inverse side), so `@Version`
  would not notice it; the lock makes a payment and an update of the lines wait for each other.
- **Circuit breaker** (Resilience4j, core module, built in code). Only "the User Service cannot
  answer" counts as a failure; an unknown id is a normal answer. Every change of state is
  logged. A page of orders asks once for every distinct owner and stops at the first failure.
- **Limits of the request:** at most 50 lines, 1 to 1000 pieces per line, no item twice, item
  price up to 99999.99, so a total always fits into `NUMERIC(12,2)`.

## REST API

All paths are under `/api`. Every request needs `Authorization: Bearer <access token>`. Errors
are `application/problem+json` (RFC 9457); a validation failure is a 400 with an `errors` list of
`{field, message}` and never the rejected values.

| Method and path | Who | Success | Errors |
|---|---|---|---|
| `POST /api/orders` | user or admin, with a profile | 201, `Location` | 400, 403 (no profile in the token), 422 (item not available, total too large) |
| `GET /api/orders/{id}` | user (own order) or admin | 200 | 404 (also for the order of somebody else) |
| `GET /api/orders` | admin | 200, a page | 400 |
| `GET /api/orders/my` | user or admin, with a profile | 200, a page | 400, 403 (no profile in the token) |
| `PUT /api/orders/{id}` | user (own order) or admin | 200 | 400, 404, 409 (status does not allow it), 422 |
| `PATCH /api/orders/{id}/cancel` | user (own order) or admin | 200, also when already cancelled | 404, 409 (a paid order) |
| `DELETE /api/orders/{id}` | user (own order, not paid) or admin | 204 | 404, 409 |
| `GET /api/items`, `GET /api/items/{id}` | any role | 200 | 404 |
| `POST /api/items`, `PUT /api/items/{id}`, `DELETE /api/items/{id}` | admin | 201 (`Location`), 200, 204 | 400, 403, 404 |

- **Owner.** A new order belongs to the profile of the token (`user_id`); the body has no owner.
  A token without `user_id` cannot place an order or list "my" orders (403), also when it is an
  admin's: an order needs an owner. The email of the token is not used.
- **Lists.** `page` (from 0), `size` (default 20, at most 100) and `sort=<property>,<asc|desc>`.
  The orders are sorted by `createdAt,desc` unless asked otherwise, the items by `id`. The
  sortable properties are `status`, `totalPrice`, `userId`, `createdAt`, `updatedAt` for the
  orders and `name`, `price`, `createdAt`, `updatedAt` for the items; `id` is always the last key.
  The answer is `{content, page, size, totalElements, totalPages}`.
- **Filters of the orders.** `startDate` and `endDate` are ISO-8601 instants
  (`2026-11-01T00:00:00Z`) and make the half-open range `[startDate, endDate)`: an order created
  exactly at `startDate` is in, one created exactly at `endDate` is out. A range that is empty
  (`startDate` not before `endDate`) is a 400. `status` is a list (`status=PENDING,PAID` or the
  parameter repeated). `userId` is for the admin's list only; `/my` ignores it, the owner is
  always the caller. The admin can also ask for the orders of one user by the path,
  `GET /api/orders/user/{userId}`, with the same filters, paging and sorting.
- **Location.** The `Location` of a created resource is built from the request URL, so behind
  the API Gateway it points to the Gateway (`server.forward-headers-strategy: framework`).

## Security

The service is a resource server. A token is verified with the public key of the Authentication
Service (`AUTH_JWKS_URI`): RS256 only, the issuer, the time (with no tolerance, by the clock of
the application) and `token_type = access`. A key set that cannot be read is a 401, never a 500.
The role comes from the claim `role` (only the exact `ADMIN` and `USER` count).

- **Two layers.** `SecurityConfig` lists every path and method with the roles that may call it
  and denies everything else (401 without a token, 403 with one, also for unknown paths). Every
  controller method repeats its role with `@PreAuthorize`, and a test fails when a method has
  none.
- **Whose order.** The controller builds a `Caller` (profile, admin or not) from the
  token; the service decides: a user reaches only his own orders, and an order of somebody else
  is the same 404 as a missing one. An admin reaches every order.
- 401 and 403 have constant texts (`Authentication is required`, `Access is denied`); every kind
  of bad token gets the same answer. Tokens, emails and keys are never logged.

## Payment events (Kafka)

When the Payment Service has the result of a payment (`SUCCESS` or `FAILED`), it writes the event
`PAYMENT_COMPLETED` to the topic `payment-events`. This service reads it and moves the order to
`PAID` or `PAYMENT_FAILED`.

```
Payment Service --(key = order id, JSON)--> [payment-events, 3 partitions] --> PaymentEventListener
                                                                                     |
                                                       OrderService.applyPaymentResult (transaction, row lock)
                                                                                     |
                                                  a record that cannot be applied --> [payment-events.DLT]
```

The event (the Payment Service pins the same JSON in its tests, `PaymentEventTest` here):

```json
{
  "eventId": "4d1f8f3e-0c0b-3b52-9c7e-1f6a2d9b7a10",
  "eventType": "PAYMENT_COMPLETED",
  "paymentId": "65f0c0ffee0123456789abcd",
  "orderId": 5,
  "userId": 7,
  "status": "SUCCESS",
  "amount": "24.00",
  "occurredAt": "2026-11-16T10:00:00.123Z"
}
```

**What an event does to an order.** The order is loaded with the row lock, so an event and a
cancel (or an update of the lines) that arrive together wait for each other. Then the event is
checked against the order: the payer must be the owner and the amount must equal the total (as a
number: `24` equals `24.00`). Then:

| Order status | `SUCCESS` | `FAILED` |
|---|---|---|
| `PENDING` | `PAID` | `PAYMENT_FAILED` |
| `PAYMENT_FAILED` | `PAID` | no change (repeated) |
| `PAID` | no change (repeated) | ignored (late) |
| `CANCELLED` | no change, WARN: the money is not returned | ignored (late) |

Kafka delivers an event at least once, so the same event can come twice; the table makes that
harmless (it changes nothing, not even the version of the row). Events of one order stay in order,
because the key is the order id and one key always goes to one partition.

**Records that are not applied.**

| Record | What happens |
|---|---|
| another payer, another amount, no such order (or a deleted one), no value, another event type | WARN in the log, the record is committed, the order is not changed |
| not JSON, a `status` that does not exist | not retried; goes to `payment-events.DLT` as it came |
| JSON without an order id, payer, status or amount, or an amount that is not a number | not retried; goes to `payment-events.DLT` |
| any other exception (the database is down, a lock times out) | retried four times after 0.5, 1, 2 and 4 seconds, then goes to `payment-events.DLT` |

A dead letter record has headers that tell where it came from and why it failed
(`kafka_dlt-original-topic`, `kafka_dlt-exception-fqcn`, ...). Nobody reads the dead letter topic
for now: the records stay there for a person to look at. The topic is declared by this service
(three partitions, like `payment-events`: a dead letter record goes to the same partition number
as the original).

**Settings** (`application.yml`): group `order-service`; `auto.offset.reset=earliest`, so a first
start reads the payments that were made before; the position is committed after every record
(`ack-mode: record`); one listener thread reads all partitions; JSON is read by
`ErrorHandlingDeserializer` with `JacksonJsonDeserializer`, without Java type headers (this
service has its own `PaymentEvent`). The Payment Service is the owner of `payment-events` and
declares it, and this service declares it too with the same shape (three partitions), so it does
not matter which of the two starts first.

How to look at it by hand (the Compose file of the Payment Service runs the broker; the
application and PostgreSQL run as usual). Write an event for an order that exists, with its
owner and its total, and look at the order:

```powershell
docker compose -f <path to PaymentService>\docker-compose.yml exec kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic payment-events --reader-property parse.key=true --reader-property key.separator="|"
# type one line: <order id>|<the JSON of the event on ONE line>, then Ctrl+C
```

Read the dead letters:

```powershell
docker compose -f <path to PaymentService>\docker-compose.yml exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic payment-events.DLT --from-beginning --formatter-property print.key=true --formatter-property print.headers=true
```

## Known limits

- A `POST` whose answer is lost and is sent again creates a second order: there is no
  idempotency key.
- A profile is cached in Redis for `CACHE_USERS_TTL` (10 minutes by default): a changed name or
  email shows up in the orders after at most that time, and the cache holds the name and the
  email of the owner as plain JSON (keep Redis on the internal network, as in the Compose files).
  Only found profiles are cached; "nobody has this id" and "the service cannot answer" are not.
  A cached profile is served even when the circuit breaker is open.
- The state of the circuit breaker lives in the memory of one instance; every replica judges the
  User Service on its own.
- When the first lookup of a page fails, the rest of the page has no user data either, although
  the User Service might have answered for the other owners. This is on purpose: a hanging
  service would otherwise cost one timeout per owner.
- A token lives 15 minutes and cannot be revoked: a user that is deactivated or deleted in the
  User Service can still use a token that he already has until it expires.
- A 401 has no `WWW-Authenticate` header (RFC 9110 asks for one), as in the other services.
- The payment of an order is started by the client in the Payment Service, which does not check
  the order. This service checks the event afterwards: an event of another payer or with another
  amount is not applied. So a payment that does not match its order stays in the Payment Service
  and the order stays `PENDING`; an admin who pays an order of somebody else with his own profile
  is such a case.
- An event that the Payment Service could not send (Kafka was down) never arrives: the order of
  a successful payment stays `PENDING` until somebody repairs it by hand.
- A record that fails with a temporary error is retried while the listener thread waits, so the
  other records of its partitions wait too (at most about eight seconds per record).
- The retry of an error that may be temporary (the database) is classified in the configuration
  and checked only by its pauses; no test breaks the database to see a retry.

## Tests

```powershell
.\mvnw verify
```

The integration tests (tag `integration`) start PostgreSQL with Testcontainers and need Docker.
To skip them: `.\mvnw verify "-DexcludedGroups=integration"`. The JaCoCo report is written to
`target/site/jacoco/`.

The tokens are real: a small HTTP server plays the key set of the Authentication Service, and
the application verifies them the way it does in production. The web layer is tested with
`@WebMvcTest` and the real security chain, the access rules for every endpoint and caller with
`AccessMatrixIntegrationTest`, and a key set that is down or stops with `KeySetNotAvailableTest`
and `KeySetOutageTest`.

The profile files are read by `SpringProfilesTest` without starting Spring.

The integration tests also start a Kafka container (image `apache/kafka`, the same as in the
Compose files) in the same shared context. The listener of the application does not start with
the context: a test of the consumer starts it for its class and stops it afterwards, and waits
until the group has consumed every record before it ends. Otherwise an event of one test could
reach the order of the next one, because every test starts the ids again.

The User Service is played by WireMock. Tests of the client use a generous read timeout (10 s)
and a short one only in the test that proves the timeout; the breaker tests switch its state with
`transitionTo...State()` and never wait for a clock.

### What tests what

Every public method of the service layer has unit tests (plain Mockito, no Spring, no database):

| Class | Unit tests | Through the REST API, with PostgreSQL and WireMock |
|---|---|---|
| `OrderService` (`create`, `getById`, `findAll`, `findOwn`, `update`, `cancel`, `delete`) | `OrderServiceTest` | `OrderApiIntegrationTest`, `OrderListApiIntegrationTest`, `OrderOwnershipIntegrationTest`, `ApiConcurrencyIntegrationTest` |
| `OrderFacade` (the same methods, with the owner of the order) | `OrderFacadeTest` | `OrderOwnerDataApiIntegrationTest` |
| `ItemService` (`create`, `getById`, `getAll`, `update`, `delete`) | `ItemServiceTest` | `ItemApiIntegrationTest` |
| `UserInfoResolver`, `UserServiceClient` (the User Service, the breaker) | `UserInfoResolverTest`, `UserServiceClientTest` | `OrderOwnerDataApiIntegrationTest` |
| `UserProfileCache`, `CacheConfig` (Redis) | `CacheConfigTest`, `FailOpenCacheErrorHandlerTest` | `UserProfileCacheIntegrationTest` (a miss calls the User Service, a hit does not, only found profiles are cached, an open breaker with an empty and with a warm cache) |
| `PriceCalculator`, `Caller` | `PriceCalculatorTest`, `CallerTest` | `OrderApiIntegrationTest` (prices) |
| `OrderService.applyPaymentResult` (the payment events) | `OrderServiceTest` | `PaymentEventConsumerIntegrationTest`, `PaymentEventCancelRaceIntegrationTest` |
| `PaymentEventListener`, `PaymentEvent`, the error handling and the topics | `PaymentEventListenerTest`, `PaymentEventTest`, `KafkaErrorHandlingConfigTest`, `KafkaTopicConfigTest` | `PaymentEventConsumerIntegrationTest`, `KafkaTopicIntegrationTest` |

The API tests send real requests with real tokens to the whole application. They prove what the
unit tests cannot: what is stored and what the answers show, ownership with two users, the
filters, pages and sorting of the lists, the `Location` header behind the Gateway
(`ForwardedHeadersIntegrationTest`), the answers when the User Service is down or its breaker is
open, the row lock under parallel requests, and that no token, email, name or key reaches a log
line (`ApiSecretsNotLoggedIntegrationTest`). `OrderVersionIntegrationTest` is an experiment on a
real database: it shows what `@Version` of an order notices and what it does not, which is why
every write takes a row lock.

The helpers of the API tests (`ApiSupport`) are static and touch no Spring context: all
integration tests share one context and one PostgreSQL container. The tests of the API set the
status PAID or PAYMENT_FAILED with SQL; the tests of the consumer produce it by an event.

Only the unit tests, to see what they cover:

```powershell
.\mvnw test "-DexcludedGroups=integration"
```

## CI pipeline

The workflow `.github/workflows/ci.yml` (GitHub Actions) runs on every push, on pull requests into
`main` and manually (Actions > CI > Run workflow).

| Job      | Step            | What it does |
|----------|-----------------|--------------|
| `build`  | Build           | `./mvnw -DskipTests package` |
| `build`  | Test            | all tests (unit and integration, Testcontainers) and the JaCoCo report |
| `build`  | Code analysis   | SonarQube Cloud; only on pull requests into `main` and on pushes to `main`; the build waits for the quality gate and fails if it is not passed |
| `build`  | Upload reports  | JUnit and JaCoCo reports as the artifact `reports` (kept 14 days) |
| `docker` | Build and push  | builds the image from the `Dockerfile` on every run (after `build` succeeded); pushes it to GHCR only on pushes to `main` or on a manual run with `publish` ticked |

The tests need no secrets and no environment variables: PostgreSQL runs in Testcontainers, the key
set of the Authentication Service and the User Service are played inside the tests. The free plan
of SonarQube Cloud analyses only `main` and pull requests into `main`, so pushes to other branches
skip the analysis. The pipeline runs the same commands as a local build:

```powershell
.\mvnw -B -ntp -DskipTests package
.\mvnw -B -ntp test
```

Published image (the package must be public to pull it without a login):

```powershell
docker pull ghcr.io/arsshark/orderservice:latest      # last build of main
docker pull ghcr.io/arsshark/orderservice:sha-<short commit id>
```

It runs like the locally built image, see "Run with Docker".

Repository settings used by the pipeline (Settings > Secrets and variables > Actions):

| Name                   | Kind     | Purpose |
|------------------------|----------|---------|
| `SONAR_TOKEN`          | secret   | token of the SonarQube Cloud project |
| `SONAR_ORGANIZATION`   | variable | SonarQube Cloud organization key |
| `SONAR_PROJECT_KEY`    | variable | SonarQube Cloud project key |

Pushing to GHCR uses the built-in `GITHUB_TOKEN`, no extra secret is needed. The `docker/*`
actions are pinned to commit SHAs (a tag can be moved, and the job may write packages); the
GitHub-owned `actions/*` stay on a major tag.

### CI troubleshooting

| Symptom | Cause and fix |
|---|---|
| The step "Code analysis" fails with an authorization error | `SONAR_TOKEN`, `SONAR_ORGANIZATION` or `SONAR_PROJECT_KEY` is missing or wrong, or Automatic Analysis is still switched on in the SonarQube Cloud project. |
| The step "Code analysis" fails after the analysis | The quality gate failed. Open the link in the log, fix the issue or, for a rule that does not apply, set the status in SonarQube Cloud with a reason. |
| A test step fails with `toomanyrequests` | Docker Hub limits the anonymous pulls of `postgres:18`. Re-run the job. |
| `docker pull` of the image is denied | The package is private. Make it public in the package settings of the repository owner. |
| The manual run has no `publish` box | The workflow file must be on `main` first. |
