# Package A — Platform Edge & Identity

**Owner:** Abidur Rahman Asig (220042152)
**Project:** Pathayam — microservice ride-sharing platform
**Services you own:** Service Registry (8761), API Gateway (8080), Identity Service (8081), Notification Service (8082)
**Databases you own:** `pathayam_identity`, `pathayam_notification`

> This file is self-contained. Everything you need — schemas, endpoints, event payloads, edge cases, test cases — is below. You do not need any other package's code to build, run, or test yours.

---

## 0. Ground rules

1. **Java 21, Spring Boot 3.3.4, Spring Cloud 2023.0.3, Maven.** Do not change these versions; the combination is known-compatible.
2. Four separate Maven modules under `services/`, each with its own `pom.xml`, `Dockerfile`, and Flyway migrations. A parent `pom.xml` with `<dependencyManagement>` is fine.
3. **All money is `BigDecimal`/`NUMERIC(12,2)`, `BDT`, scale 2, `HALF_UP`, serialised as a JSON string.** (Not used much in this package, but Notification bodies may echo amounts.)
4. **All timestamps are `TIMESTAMPTZ` stored in UTC**, serialised ISO-8601 with `Z` and milliseconds.
5. **All IDs are UUID v4**, lowercase canonical strings.
6. Package naming: `com.pathayam.<service>` — e.g. `com.pathayam.identity`, `com.pathayam.gateway`.
7. Never log a password, a raw JWT, a refresh token, or a private key. Log the `jti` if you need to correlate.
8. Every service exposes `/actuator/health`, `/actuator/info`, `/actuator/prometheus`.
9. **Git:** set `git config user.name "Abidur Rahman Asig"` and your student email. Commit messages must contain **no** `Co-Authored-By` trailer, no AI/assistant name, no "Generated with", no emoji-robot. Do not commit `.claude/`, `CLAUDE.md`, or any chat transcript. Conventional Commits, imperative mood. Branches: `ara/<service>/<topic>`.

---

## 1. Service Registry (Eureka) — port 8761

The smallest module in the project. Do not over-build it.

**Dependencies:** `spring-cloud-starter-netflix-eureka-server`, `spring-boot-starter-actuator`.

**Main class:**
```java
@SpringBootApplication
@EnableEurekaServer
public class ServiceRegistryApplication { ... }
```

**`application.yml`:**
```yaml
server:
  port: 8761
spring:
  application:
    name: service-registry
eureka:
  instance:
    hostname: ${EUREKA_HOSTNAME:localhost}
    prefer-ip-address: true
  client:
    register-with-eureka: false     # the registry does not register with itself
    fetch-registry: false
  server:
    enable-self-preservation: false # off for a demo cluster, or dead instances linger
    eviction-interval-timer-in-ms: 10000
management:
  endpoints:
    web:
      exposure:
        include: health,info,prometheus
```

**Critical, do not skip — Docker/Eureka defect (Plan §6 #9):** every Pathayam service, including yours, must set `eureka.instance.prefer-ip-address=true` and an explicit `eureka.instance.hostname`. Without it, services register under container-internal hostnames the host cannot resolve, and the whole thing "works in the IDE, breaks in Compose".

**Client block that every other service uses** (put it in your README so the team copies the same thing):
```yaml
eureka:
  client:
    service-url:
      defaultZone: ${EUREKA_URL:http://localhost:8761/eureka/}
  instance:
    prefer-ip-address: true
    hostname: ${SERVICE_HOSTNAME:localhost}
    lease-renewal-interval-in-seconds: 10
    lease-expiration-duration-in-seconds: 30
```

**Test:** one `@SpringBootTest` that asserts the context loads and `GET /actuator/health` returns `{"status":"UP"}`. That is the whole test suite. Do not write more.

---

## 2. Identity Service — port 8081, database `pathayam_identity`

### 2.1 Responsibilities

Registration and login for riders and drivers, RS256 JWT issuance, a JWKS endpoint the whole platform validates against, refresh-token rotation with reuse detection, role-based access, account lockout, and basic profile management.

### 2.2 Schema (Flyway `V1__identity_init.sql`)

```sql
CREATE EXTENSION IF NOT EXISTS "pgcrypto";

CREATE TABLE users (
    id                  UUID PRIMARY KEY,
    email               VARCHAR(254) NOT NULL,
    email_normalized    VARCHAR(254) NOT NULL,     -- lowercase, trimmed
    password_hash       VARCHAR(72)  NOT NULL,     -- BCrypt
    full_name           VARCHAR(120) NOT NULL,
    phone               VARCHAR(20)  NOT NULL,
    status              VARCHAR(20)  NOT NULL,     -- ACTIVE | LOCKED | DISABLED
    failed_attempts     INT          NOT NULL DEFAULT 0,
    locked_until        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version             BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_users_email_normalized UNIQUE (email_normalized),
    CONSTRAINT uq_users_phone            UNIQUE (phone),
    CONSTRAINT ck_users_status           CHECK (status IN ('ACTIVE','LOCKED','DISABLED'))
);

CREATE TABLE roles (
    id    SMALLINT PRIMARY KEY,
    name  VARCHAR(20) NOT NULL UNIQUE
);
INSERT INTO roles (id, name) VALUES (1,'RIDER'), (2,'DRIVER'), (3,'ADMIN');

CREATE TABLE user_roles (
    user_id UUID     NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role_id SMALLINT NOT NULL REFERENCES roles(id),
    PRIMARY KEY (user_id, role_id)
);

CREATE TABLE refresh_tokens (
    id            UUID PRIMARY KEY,
    user_id       UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash    CHAR(64)    NOT NULL,            -- SHA-256 hex of the raw token
    family_id     UUID        NOT NULL,            -- rotation lineage
    issued_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at    TIMESTAMPTZ NOT NULL,
    used_at       TIMESTAMPTZ,                     -- non-null once redeemed
    revoked_at    TIMESTAMPTZ,
    CONSTRAINT uq_refresh_token_hash UNIQUE (token_hash)
);
CREATE INDEX ix_refresh_tokens_user   ON refresh_tokens(user_id);
CREATE INDEX ix_refresh_tokens_family ON refresh_tokens(family_id);

CREATE TABLE login_attempts (
    id          BIGSERIAL PRIMARY KEY,
    email_norm  VARCHAR(254) NOT NULL,
    ip_address  VARCHAR(45),
    successful  BOOLEAN      NOT NULL,
    attempted_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_login_attempts_email_time ON login_attempts(email_norm, attempted_at DESC);

CREATE TABLE signing_keys (
    kid          VARCHAR(64) PRIMARY KEY,
    public_pem   TEXT        NOT NULL,
    private_pem  TEXT        NOT NULL,             -- encrypted at rest in production; plain in the demo
    algorithm    VARCHAR(10) NOT NULL DEFAULT 'RS256',
    active       BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    retired_at   TIMESTAMPTZ
);
CREATE UNIQUE INDEX uq_signing_keys_one_active ON signing_keys(active) WHERE active = TRUE;
```

Note `uq_signing_keys_one_active`: a partial unique index that makes "exactly one active signing key" a database invariant instead of a code convention. Rotation must retire the old key in the same transaction that activates the new one.

### 2.3 Endpoints

All request bodies are `application/json`. All error bodies use the frozen envelope in §7.

#### `POST /auth/register` — public

```json
{
  "email": "rider@example.com",
  "password": "Str0ng!Passw0rd",
  "fullName": "Rahim Uddin",
  "phone": "+8801711223344",
  "roles": ["RIDER"]
}
```

Validation:
- `email` — RFC-5322-ish, ≤ 254 chars, required. Normalise with `trim().toLowerCase(Locale.ROOT)` before uniqueness check and storage.
- `password` — 10..72 characters, at least one upper, one lower, one digit, one symbol. **72 is a hard ceiling: BCrypt silently truncates beyond 72 bytes.** Reject longer input with 400 rather than truncating.
- `fullName` — 2..120 chars, required.
- `phone` — E.164, `^\+?[1-9]\d{7,14}$`, required, unique.
- `roles` — non-empty subset of `["RIDER","DRIVER"]`. **`ADMIN` may never be self-assigned** — reject with 403 if requested.

Response `201`:
```json
{ "userId": "uuid", "email": "rider@example.com", "roles": ["RIDER"], "createdAt": "2026-08-14T10:15:30.123Z" }
```

Errors: `409 CONFLICT` on duplicate email or phone; `400 VALIDATION_ERROR` otherwise; `403 FORBIDDEN` on `ADMIN` request.

#### `POST /auth/login` — public

```json
{ "email": "rider@example.com", "password": "Str0ng!Passw0rd" }
```

Response `200`:
```json
{
  "accessToken": "eyJhbGciOiJSUzI1NiIsImtpZCI6…",
  "refreshToken": "9f1c…",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "userId": "uuid",
  "roles": ["RIDER"]
}
```

Behaviour:
- Record every attempt in `login_attempts`.
- On failure increment `users.failed_attempts`. At **5** consecutive failures set `status='LOCKED'` and `locked_until = now() + 15 minutes`.
- On success reset `failed_attempts` to 0 and clear `locked_until`.
- If `locked_until > now()`, return `401 UNAUTHENTICATED` with message `"Account temporarily locked"`. **Do not** return 423 or a different code for a locked account than for a wrong password beyond that message — and never say "wrong password" vs "no such user". Both must be `401` with the identical generic message `"Invalid email or password"`, otherwise you have built a user-enumeration oracle.
- Compare the password with BCrypt **even when the user does not exist**, against a fixed dummy hash, so response time does not reveal existence. This is a timing-attack defence and is a graded requirement.

#### `POST /auth/refresh` — public

```json
{ "refreshToken": "9f1c…" }
```

Rotation algorithm — implement exactly:

1. Hash the presented token with SHA-256 (hex). Look it up by `token_hash`.
2. Not found → `401`.
3. `revoked_at` non-null, **or** `used_at` non-null → **token reuse detected**. Revoke *every* token in that `family_id` (`UPDATE refresh_tokens SET revoked_at = now() WHERE family_id = ? AND revoked_at IS NULL`) and return `401`. This is the whole point of families: a stolen-and-replayed token kills the session for the thief and the victim alike, and you find out.
4. `expires_at <= now()` → `401`.
5. Otherwise: mark `used_at = now()`, issue a **new** refresh token in the **same** `family_id`, and a new access token. Return both.

Do all of steps 3–5 inside one transaction with `SELECT … FOR UPDATE` on the row, otherwise two concurrent refreshes both succeed.

#### `POST /auth/logout` — authenticated

Body `{ "refreshToken": "9f1c…" }`. Revokes the whole family. Always returns `204`, even if the token was already dead (do not leak validity).

#### `GET /auth/me` — authenticated

```json
{ "userId": "uuid", "email": "…", "fullName": "…", "phone": "…", "roles": ["RIDER"], "status": "ACTIVE", "createdAt": "…Z" }
```

#### `PATCH /auth/me` — authenticated

Body may contain `fullName`, `phone`. Email and roles are **not** editable here. `409` on phone collision.

#### `POST /auth/change-password` — authenticated

`{ "currentPassword": "…", "newPassword": "…" }`. Verify current, apply the same strength rules, then **revoke every refresh-token family for that user**. Returns `204`.

#### `GET /auth/.well-known/jwks.json` — public, no auth, cacheable

```json
{
  "keys": [
    { "kty": "RSA", "use": "sig", "alg": "RS256", "kid": "2026-08-a1b2c3",
      "n": "<base64url modulus>", "e": "AQAB" }
  ]
}
```

Include **retired-but-not-expired** keys too, so tokens signed just before a rotation still validate. Set `Cache-Control: public, max-age=300`.

#### `POST /auth/keys/rotate` — `ADMIN` only

Generates a new RSA-2048 key pair, inserts it `active=true`, sets the previous key `active=false, retired_at=now()`, in one transaction. Returns the new `kid`.

### 2.4 Token issuance details

- Library: `com.nimbusds:nimbus-jose-jwt` (or `spring-security-oauth2-jose`).
- Header must include `kid` and `alg: RS256`. Without `kid`, multi-key JWKS validation cannot pick the right key.
- Claims exactly as in Contracts §4.1: `iss=pathayam-identity`, `sub`, `aud=pathayam`, `iat`, `exp`, `jti`, `tokenType`, `roles`, `email`.
- Access TTL 900 s, refresh TTL 30 days.
- The **refresh token is not a JWT.** It is 32 bytes from `SecureRandom`, base64url-encoded, stored only as a SHA-256 hash. Storing raw refresh tokens is a graded defect.
- On first startup, if `signing_keys` is empty, generate and persist a key pair. Do not regenerate on every boot — every restart would invalidate every issued token.

---

## 3. API Gateway — port 8080

### 3.1 Responsibilities

Single entry point. JWT validation, header stripping and injection, correlation IDs, per-user rate limiting, CORS, circuit breakers with fallbacks, and WebSocket pass-through.

**Dependencies:** `spring-cloud-starter-gateway`, `spring-boot-starter-oauth2-resource-server`, `spring-cloud-starter-circuitbreaker-reactor-resilience4j`, `spring-boot-starter-data-redis-reactive`, `spring-cloud-starter-netflix-eureka-client`.

> Spring Cloud Gateway is **reactive (WebFlux)**. Do not add `spring-boot-starter-web` to this module — the servlet stack and WebFlux both try to own the port and the app fails to start with a confusing error. This is the single most common mistake in this module.

### 3.2 Routes

```yaml
spring:
  cloud:
    gateway:
      routes:
        - id: identity
          uri: lb://identity-service
          predicates: [ "Path=/auth/**" ]
        - id: rider
          uri: lb://rider-service
          predicates: [ "Path=/riders/**" ]
          filters: [ "RequireRole=RIDER" ]
        - id: driver
          uri: lb://driver-service
          predicates: [ "Path=/drivers/**" ]
          filters: [ "RequireRole=DRIVER" ]
        - id: matching
          uri: lb://matching-service
          predicates: [ "Path=/matching/**" ]
          filters: [ "RequireRole=ADMIN" ]
        - id: trip
          uri: lb://trip-service
          predicates: [ "Path=/trips/**" ]
          filters: [ "RequireRole=RIDER,DRIVER" ]
        - id: payment
          uri: lb://payment-service
          predicates: [ "Path=/payments/**" ]
          filters: [ "RequireRole=RIDER,ADMIN" ]
        - id: notification
          uri: lb://notification-service
          predicates: [ "Path=/notifications/**" ]
        - id: assistant
          uri: lb://rag-service
          predicates: [ "Path=/assistant/**" ]
        - id: driver-ws
          uri: lb:ws://driver-service            # note the ws:// scheme
          predicates: [ "Path=/ws/**" ]
```

**The `lb:ws://` scheme on the WebSocket route is required.** With plain `lb://`, the upgrade handshake 404s (Plan §6 #13). Run a single gateway instance for the demo; note in your README that scaling the gateway would need sticky sessions.

Public paths (no JWT required): `/auth/register`, `/auth/login`, `/auth/refresh`, `/auth/.well-known/jwks.json`, `/actuator/health`, and `OPTIONS` preflight on everything.

### 3.3 Filters — order matters

Implement as `GlobalFilter`s with explicit `getOrder()`:

| Order | Filter | Behaviour |
|---|---|---|
| -200 | `HeaderSanitizingFilter` | **Removes** every inbound `X-User-Id`, `X-User-Roles`, `X-User-Email`, `X-Internal-*` header. Runs before anything else. |
| -150 | `CorrelationIdFilter` | Reads `X-Correlation-Id`; if absent **or not a valid UUID**, generates one. Puts it in the MDC and on the response. |
| -100 | `JwtAuthenticationFilter` | Validates `Authorization: Bearer <jwt>` against the JWKS URI. Skips public paths. |
| -50 | `IdentityPropagationFilter` | Sets `X-User-Id`, `X-User-Roles`, `X-User-Email` from validated claims. |
| 0 | `RequireRole` (per-route `GatewayFilter`) | 403 unless the token carries at least one of the listed roles. |

**`HeaderSanitizingFilter` is the fix for the authentication-bypass defect (Plan §6 #8).** Without it a client sends `X-User-Id: <someone else's uuid>` and every downstream service in `dev` mode believes it. Write the test that proves it is stripped.

JWT validation config:
```yaml
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          jwk-set-uri: ${JWKS_URI:http://localhost:8081/auth/.well-known/jwks.json}
```
Also validate `iss == "pathayam-identity"`, `aud` contains `"pathayam"`, and `tokenType == "access"`. **Rejecting `tokenType: "refresh"` at the gateway matters** — otherwise a 30-day refresh token works as an access token everywhere.

Allow 60 s clock skew.

### 3.4 Rate limiting

Use the built-in `RequestRateLimiter` with `RedisRateLimiter` — do not write your own bucket.

```yaml
- name: RequestRateLimiter
  args:
    redis-rate-limiter.replenishRate: 20      # tokens/sec
    redis-rate-limiter.burstCapacity: 40
    key-resolver: "#{@userKeyResolver}"
```

```java
@Bean
KeyResolver userKeyResolver() {
    return exchange -> Mono.just(
        Optional.ofNullable(exchange.getRequest().getHeaders().getFirst("X-User-Id"))
                .orElseGet(() -> Optional.ofNullable(exchange.getRequest().getRemoteAddress())
                        .map(a -> a.getAddress().getHostAddress()).orElse("anonymous")));
}
```

Tighter limits on `/auth/login` and `/auth/register`: `replenishRate 1`, `burstCapacity 5`, keyed on client IP. On limit, return `429 RATE_LIMITED` with a `Retry-After` header.

### 3.5 Circuit breakers

```yaml
filters:
  - name: CircuitBreaker
    args:
      name: riderCb
      fallbackUri: forward:/fallback/rider
```

```yaml
resilience4j:
  circuitbreaker:
    instances:
      riderCb:
        slidingWindowSize: 20
        failureRateThreshold: 50
        waitDurationInOpenState: 10s
        permittedNumberOfCallsInHalfOpenState: 3
  timelimiter:
    instances:
      riderCb:
        timeoutDuration: 5s
```

Fallback controller returns `503` with `error: "UPSTREAM_UNAVAILABLE"` in the frozen envelope. One circuit breaker per downstream service — a shared one means one slow service trips the whole platform.

### 3.6 CORS

```yaml
spring:
  cloud:
    gateway:
      globalcors:
        cors-configurations:
          '[/**]':
            allowedOrigins: "${FRONTEND_ORIGIN:http://localhost:3000}"
            allowedMethods: [GET, POST, PUT, PATCH, DELETE, OPTIONS]
            allowedHeaders: "*"
            exposedHeaders: [X-Correlation-Id]
            allowCredentials: true
            maxAge: 3600
```

`allowedOrigins: "*"` together with `allowCredentials: true` is rejected by browsers and by the spec. Use the explicit origin.

**SSE note:** the `/assistant/chat/stream` route streams Server-Sent Events. Do not add any response-buffering filter (e.g. a modify-response-body filter) to that route or the stream arrives in one lump at the end.

---

## 4. Notification Service — port 8082, database `pathayam_notification`

### 4.1 Responsibilities

Consume platform events, render notifications from templates, persist them, expose them for the client to poll, and prove that a notification failure never fails the business flow.

### 4.2 Schema (`V1__notification_init.sql`)

```sql
CREATE TABLE notifications (
    id           UUID PRIMARY KEY,
    user_id      UUID         NOT NULL,
    channel      VARCHAR(10)  NOT NULL,     -- PUSH | SMS | EMAIL | IN_APP
    template     VARCHAR(60)  NOT NULL,
    title        VARCHAR(160) NOT NULL,
    body         VARCHAR(500) NOT NULL,
    data         JSONB        NOT NULL DEFAULT '{}'::jsonb,
    status       VARCHAR(12)  NOT NULL,     -- PENDING | SENT | FAILED
    read_at      TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at      TIMESTAMPTZ,
    attempts     INT          NOT NULL DEFAULT 0,
    last_error   VARCHAR(500),
    CONSTRAINT ck_notif_channel CHECK (channel IN ('PUSH','SMS','EMAIL','IN_APP')),
    CONSTRAINT ck_notif_status  CHECK (status  IN ('PENDING','SENT','FAILED'))
);
CREATE INDEX ix_notifications_user_created ON notifications(user_id, created_at DESC);
CREATE INDEX ix_notifications_unread       ON notifications(user_id) WHERE read_at IS NULL;

CREATE TABLE processed_event (
    event_id     UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE notification_log (
    id            BIGSERIAL PRIMARY KEY,
    notification_id UUID     REFERENCES notifications(id) ON DELETE CASCADE,
    event_type    VARCHAR(60) NOT NULL,
    detail        VARCHAR(500),
    logged_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

### 4.3 RabbitMQ consumption

The Notification Service is a pure consumer. It binds dedicated durable queues to the `pathayam.events` topic exchange on startup via Spring AMQP `@Configuration` beans.

Queues consumed (each is a durable, exclusive queue bound with the matching routing key):

| Routing Key | Queue |
|---|---|
| `pathayam.ride.matched` | `pathayam.notification.ride.matched` |
| `pathayam.ride.no_driver_found` | `pathayam.notification.ride.no_driver_found` |
| `pathayam.ride.cancelled` | `pathayam.notification.ride.cancelled` |
| `pathayam.trip.status.changed` | `pathayam.notification.trip.status.changed` |
| `pathayam.payment.settled` | `pathayam.notification.payment.settled` |
| `pathayam.notification.requested` | `pathayam.notification.notification.requested` |

Envelope (identical on every topic — this is frozen):
```json
{
  "eventId": "uuid", "eventType": "ride.matched",
  "occurredAt": "2026-08-14T10:15:30.123Z", "version": 1,
  "correlationId": "uuid", "payload": { }
}
```

Payloads you consume — reproduce these DTOs exactly:

```json
// ride.matched
{ "rideRequestId":"uuid","riderId":"uuid","driverId":"uuid","tripId":"uuid",
  "vehicleType":"CAR","matchedAt":"…Z",
  "pickupLatitude":23.780636,"pickupLongitude":90.419325,
  "dropoffLatitude":23.750890,"dropoffLongitude":90.393500,
  "estimatedDistanceKm":6.482,"estimatedFare":"222.60" }

// ride.no_driver_found
{ "rideRequestId":"uuid","riderId":"uuid","attempts":3,"decidedAt":"…Z" }

// ride.cancelled
{ "rideRequestId":"uuid","riderId":"uuid","reason":"RIDER_CHANGED_MIND","cancelledAt":"…Z" }

// trip.status.changed
{ "tripId":"uuid","rideRequestId":"uuid","riderId":"uuid","driverId":"uuid",
  "previousStatus":"MATCHED","status":"ONGOING","distanceKm":0.0,"durationSeconds":0,
  "fare":null,"cancellationFee":null,"changedAt":"…Z" }

// payment.settled
{ "paymentId":"uuid","tripId":"uuid","riderId":"uuid","driverId":"uuid",
  "amount":"222.60","currency":"BDT","status":"SUCCEEDED","method":"MOCK_CARD","settledAt":"…Z" }

// notification.requested
{ "userId":"uuid","channel":"PUSH","template":"RIDE_MATCHED","title":"…","body":"…",
  "data":{"tripId":"uuid"},"requestedAt":"…Z" }
```

**Idempotency, mandatory:** in the same transaction as the insert, `INSERT INTO processed_event(event_id) VALUES (?)`. If it violates the primary key, the event is a duplicate — ack the AMQP message and return without doing anything. RabbitMQ delivers at-least-once; without this the rider gets the same "Driver on the way" push four times.

Spring AMQP consumer configuration:
```yaml
spring:
  rabbitmq:
    host: ${RABBITMQ_HOST:localhost}
    port: ${RABBITMQ_PORT:5672}
    username: ${RABBITMQ_USER:guest}
    password: ${RABBITMQ_PASSWORD:guest}
    publisher-confirm-type: correlated
    publisher-returns: true
    listener:
      simple:
        acknowledge-mode: manual
        retry:
          enabled: true
          initial-interval: 1000ms
          multiplier: 2.0
          max-attempts: 3
```

Error handling: configure a `MessageRecoverer` that publishes to the dead-letter exchange (`pathayam.events.dlx`) after 3 failed attempts with exponential backoff (1 s, 2 s, 4 s). **Deserialization failures must not be retried** — a malformed message is malformed forever. Configure `StatefulRetryOperationsInterceptor` with a `MessageKeyGenerator` and add `JsonParseException` and `IllegalArgumentException` as non-retryable, so they are immediately routed to the DLQ (`pathayam.notification.<event>.dlq`) without consuming retry slots.

### 4.4 Templates

Hardcode a `Map<String, Template>` — do not build a template engine.

| Event → template | Recipient | Title | Body |
|---|---|---|---|
| `ride.matched` | rider | `Driver on the way` | `Your {vehicleType} has been assigned. Estimated fare BDT {estimatedFare}.` |
| `ride.matched` | driver | `New trip assigned` | `Pickup at {pickupAddress}. Head there now.` |
| `ride.no_driver_found` | rider | `No driver available` | `We could not find a driver after {attempts} attempts. Please try again.` |
| `ride.cancelled` | rider | `Ride cancelled` | `Your ride request was cancelled.` |
| `trip.status.changed → DRIVER_ARRIVED` | rider | `Driver has arrived` | `Your driver is waiting at the pickup point.` |
| `trip.status.changed → ONGOING` | rider | `Trip started` | `Enjoy your ride.` |
| `trip.status.changed → COMPLETED` | rider | `Trip completed` | `Fare BDT {fare}. Tap to rate your driver.` |
| `trip.status.changed → CANCELLED_*` | both | `Trip cancelled` | `The trip was cancelled.{cancellationFee?" A fee of BDT {cancellationFee} applies."} ` |
| `payment.settled → SUCCEEDED` | rider | `Payment successful` | `BDT {amount} paid.` |
| `payment.settled → FAILED` | rider | `Payment failed` | `We could not process BDT {amount}. Please update your payment method.` |

`ride.matched` produces **two** notification rows (rider and driver). Both share the source `eventId`, so make `processed_event` the idempotency key and insert both rows in the same transaction — not one row per event.

Delivery is simulated: log at INFO, write `notification_log`, set `status='SENT'`, `sent_at=now()`. Never throw from the delivery step. Wrap it in try/catch, set `status='FAILED'` and `last_error`, and **still `basicAck` the AMQP message** — a broken notification must not stall the ride flow (this is the entire justification for making Notification a separate service).

### 4.5 Endpoints

| Method | Path | Auth | Behaviour |
|---|---|---|---|
| `GET` | `/notifications` | authenticated | Page of the caller's notifications. Query: `page` (0), `size` (20, max 100), `unreadOnly` (false). Sorted `created_at DESC`. |
| `GET` | `/notifications/unread-count` | authenticated | `{ "count": 3 }` |
| `POST` | `/notifications/{id}/read` | authenticated | Sets `read_at` if null. `204`. `404` if not found **or not owned by the caller** — do not 403, that confirms the id exists. |
| `POST` | `/notifications/read-all` | authenticated | Marks all unread as read. `204`. |
| `GET` | `/notifications/user/{userId}` | `ADMIN` | Admin view. `403` for anyone else. |

Ownership: derive the caller from `X-User-Id` (dev mode) or the JWT `sub` (jwks mode). **Never** take a user id from the request body or query string for a non-admin route.

---

## 5. Security mode (`dev` vs `jwks`) — required in Identity and Notification

Both services read:

```yaml
pathayam:
  security:
    mode: ${PATHAYAM_SECURITY_MODE:jwks}   # jwks | dev
    jwks-uri: ${JWKS_URI:http://localhost:8081/auth/.well-known/jwks.json}
```

- `jwks` — standard `oauth2ResourceServer().jwt()` with the JWKS URI. Extract `roles` into authorities as `ROLE_RIDER` etc.
- `dev` — a filter that reads `X-User-Id` and `X-User-Roles`, builds an `Authentication`, and skips JWT validation entirely. `401` if `X-User-Id` is missing or not a UUID.

Log `WARN: pathayam.security.mode=dev — JWT validation is DISABLED. Never use this outside local development.` on startup when `dev` is active. Add a test asserting the warning is emitted.

This flag is what lets Utsho, Taj, and Khan run their services without your Identity Service. Ship it early — it unblocks three people.

---

## 6. Configuration reference

`application.yml` skeleton shared by Identity and Notification:

```yaml
spring:
  application:
    name: identity-service            # or notification-service
  datasource:
    url: jdbc:postgresql://${DB_HOST:localhost}:5432/pathayam_identity
    username: ${DB_USER:identity_user}
    password: ${DB_PASSWORD:identity_pass}
  jpa:
    hibernate:
      ddl-auto: validate              # never 'update' — Flyway owns the schema
    open-in-view: false               # avoids lazy-loading surprises and held connections
    properties:
      hibernate.jdbc.time_zone: UTC
  flyway:
    enabled: true
    locations: classpath:db/migration
server:
  port: 8081
  error:
    include-stacktrace: never
management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.show-details: when-authorized
logging:
  pattern:
    level: "%5p [${spring.application.name},%X{correlationId:-}]"
```

`ddl-auto: validate` plus Flyway is deliberate: `update` will happily add a column that no migration created, and then the schema differs between your laptop and the demo machine.

---

## 7. Error envelope

Implement one `@RestControllerAdvice` per service producing exactly:

```json
{
  "timestamp": "2026-08-14T10:15:30.123Z",
  "status": 400,
  "error": "VALIDATION_ERROR",
  "message": "password must be at least 10 characters",
  "path": "/auth/register",
  "correlationId": "0f1a2b3c-4d5e-6f70-8192-a3b4c5d6e7f8"
}
```

Map: `MethodArgumentNotValidException`/`ConstraintViolationException` → `VALIDATION_ERROR` 400; `BadCredentialsException`/`JwtException` → `UNAUTHENTICATED` 401; `AccessDeniedException` → `FORBIDDEN` 403; `EntityNotFoundException` → `NOT_FOUND` 404; `DataIntegrityViolationException`/`OptimisticLockException` → `CONFLICT` 409; everything else → `INTERNAL_ERROR` 500 with a **generic** message. Log the real exception at ERROR with the correlation id; never put a stack trace or SQL text in the response.

---

## 8. Edge cases — every one of these needs a test

### Identity Service

| # | Case | Required behaviour |
|---|---|---|
| A1 | Register with an email that differs only by case or surrounding whitespace (`" Rider@Example.com "`) | Normalised; treated as duplicate; `409` |
| A2 | Register with a password of 73+ characters | `400`, not silent BCrypt truncation |
| A3 | Register with `roles: ["ADMIN"]` | `403` — admin is never self-assignable |
| A4 | Register with `roles: []` or `roles` absent | `400` |
| A5 | Register with `roles: ["RIDER","DRIVER"]` | `201` — dual role is legal |
| A6 | Two concurrent registrations, same email | Exactly one `201`, the other `409` via the unique constraint (not a pre-check) |
| A7 | Login, wrong password, 5× | 5th response `401`; account `LOCKED` for 15 min |
| A8 | Login to a locked account with the **correct** password | `401`, stays locked, `failed_attempts` not incremented further |
| A9 | Login after `locked_until` has passed | Succeeds; counter reset |
| A10 | Login with a non-existent email | `401` with the **same** message and comparable latency as a wrong password |
| A11 | Refresh with a token already used once | `401` **and** the entire family revoked |
| A12 | Refresh with a token from a revoked family | `401` |
| A13 | Refresh with an expired token | `401` |
| A14 | Two concurrent refreshes with the same token | Exactly one succeeds; the other triggers reuse detection |
| A15 | Access token used on `/auth/refresh` | `401` (wrong `tokenType`) |
| A16 | Refresh token used as `Authorization: Bearer` | `401` at the gateway (`tokenType != "access"`) |
| A17 | Change password | All refresh families revoked; the old refresh token now `401`s |
| A18 | Token signed by the previous key, after rotation | Still validates — the retired key stays in JWKS until its tokens expire |
| A19 | Token with `alg: none` or `alg: HS256` | Rejected. **Never** accept an algorithm the token itself declares; pin RS256 |
| A20 | Token with `aud` other than `pathayam` | `401` |
| A21 | Token `exp` 30 s in the past | Accepted (60 s skew). `exp` 120 s in the past → `401` |
| A22 | Restart the service | Signing key is loaded from the DB, previously issued tokens still validate |
| A23 | `PATCH /auth/me` with a phone belonging to another user | `409` |
| A24 | Email with a Unicode homoglyph domain | Normalised the same way; still hits the unique constraint if it collides |

### API Gateway

| # | Case | Required behaviour |
|---|---|---|
| A25 | Client sends `X-User-Id: <victim uuid>` with a **valid** token for someone else | Header stripped; downstream sees the token's `sub`, not the client's claim |
| A26 | Client sends `X-User-Id` with **no** token, to a protected route | `401` |
| A27 | Client sends `X-Correlation-Id: not-a-uuid` | Replaced with a fresh UUID |
| A28 | `RIDER`-only token on `/drivers/**` | `403` |
| A29 | Dual-role `["RIDER","DRIVER"]` token on `/drivers/**` | Allowed |
| A30 | Downstream service returns 500 twenty times | Circuit opens; further calls get `503 UPSTREAM_UNAVAILABLE` without hitting the service |
| A31 | Downstream takes 10 s | Time-limiter fires at 5 s → `503` |
| A32 | 100 requests/second from one user | `429` with `Retry-After` after the burst is spent |
| A33 | 20 login attempts/minute from one IP | `429` on the auth-specific limiter |
| A34 | `OPTIONS` preflight from `http://localhost:3000` | `200` with CORS headers, **no** auth required |
| A35 | Request from an unlisted origin | No `Access-Control-Allow-Origin` header |
| A36 | WebSocket upgrade to `/ws/driver-location` | `101 Switching Protocols`, not `404` |
| A37 | Identity Service down, request to `/auth/login` | `503`, not a 500 stack trace |
| A38 | Redis down | Rate limiter must **fail open** (allow the request, log WARN) — a cache outage must not take down the platform |
| A39 | SSE request to `/assistant/chat/stream` | Chunks arrive progressively, not buffered until the end |

### Notification Service

| # | Case | Required behaviour |
|---|---|---|
| A40 | Same `eventId` delivered twice | Second delivery is a no-op; exactly one notification row |
| A41 | `ride.matched` consumed | **Two** rows created (rider + driver), one transaction |
| A42 | Simulated delivery throws | Row saved `status='FAILED'`, `last_error` set, AMQP message still acked (`basicAck`) |
| A43 | Malformed JSON in a queue | Not retried; immediately routed to `pathayam.notification.<event>.dlq`; queue continues consuming |
| A44 | Unknown `eventType` | Logged at DEBUG, acked, no row |
| A45 | `trip.status.changed` with a status that has no template | Acked, no row, no exception |
| A46 | `GET /notifications/{id}/read` for another user's notification | `404`, not `403` |
| A47 | `size=5000` | Clamped to 100 |
| A48 | `page=-1` | `400` |
| A49 | Two notifications with identical `created_at` | Pagination stays stable — add `id` as a tie-breaker in the sort |
| A50 | Event whose `payload.fare` is `null` on a `COMPLETED` status | Template renders without a null pointer; either skip or use a placeholder |

---

## 9. Test plan

Build tooling: JUnit 5, AssertJ, Mockito, `spring-boot-starter-test`, Testcontainers (`postgresql`, `rabbitmq`), `spring-rabbit-test`, `jacoco`.

### 9.1 Unit tests (no Spring context)

| Class under test | Tests |
|---|---|
| `PasswordPolicyValidator` | accepts a valid password; rejects short, no-digit, no-symbol, no-upper, 73-char |
| `EmailNormalizer` | trims, lowercases, is idempotent |
| `JwtIssuer` | claim set matches the contract exactly; `kid` present; `alg` is RS256; `exp - iat == 900` |
| `JwtValidator` | rejects `alg:none`, wrong `iss`, wrong `aud`, `tokenType:refresh`, expired beyond skew; accepts within skew |
| `RefreshTokenService` | rotation issues a new token in the same family; reuse revokes the family; expired rejected |
| `LockoutPolicy` | locks at exactly 5; unlocks after 15 min; success resets |
| `TemplateRenderer` | every template in §4.4 renders; missing optional placeholder does not throw |
| `CorrelationIdFilter` | invalid UUID replaced; valid UUID preserved |
| `HeaderSanitizingFilter` | all `X-User-*` removed from the mutated request |

### 9.2 Slice tests

- `@WebMvcTest` on `AuthController` with a mocked service: status codes and the error envelope shape for every documented failure.
- `@DataJpaTest` with Testcontainers Postgres: unique constraints (A1, A6, A23), the partial index on `signing_keys`, refresh-token family queries.

### 9.3 Integration tests (Testcontainers)

| Test | Setup | Assertion |
|---|---|---|
| `IdentityFlowIT` | Postgres container | register → login → call `/auth/me` → refresh → old refresh 401s → logout → new refresh 401s |
| `KeyRotationIT` | Postgres container | issue token → rotate → old token still validates → JWKS has 2 keys → exactly one row has `active=true` |
| `ConcurrentRefreshIT` | Postgres container | 2 threads refresh the same token → exactly 1 success, family revoked |
| `NotificationConsumerIT` | Postgres + RabbitMQ containers | publish `ride.matched` to the exchange → 2 rows; publish the identical envelope again → still 2 rows |
| `NotificationDltIT` | RabbitMQ container | publish malformed JSON to the queue → lands on `pathayam.notification.ride.matched.dlq` within 10 s; the next valid message is still consumed |
| `GatewayHeaderSpoofIT` | WireMock stub backend | send `X-User-Id: <attacker choice>` + a valid token for another user → the stub receives the **token's** `sub` |
| `GatewayCircuitBreakerIT` | WireMock returning 500 | after 20 calls, the 21st returns 503 without reaching WireMock (assert on WireMock's request count) |
| `GatewayRateLimitIT` | Redis container | burst past capacity → 429 with `Retry-After` |

### 9.4 Manual smoke script

Ship `scripts/smoke-a.sh`:
```bash
curl -s -XPOST localhost:8081/auth/register -H 'Content-Type: application/json' \
  -d '{"email":"r1@test.com","password":"Str0ng!Passw0rd","fullName":"Rider One","phone":"+8801700000001","roles":["RIDER"]}'
```
```bash
curl -s -XPOST localhost:8081/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"r1@test.com","password":"Str0ng!Passw0rd"}'
```
```bash
curl -s localhost:8081/auth/.well-known/jwks.json | head -c 400
```

---

## 10. Deliverables checklist

- [ ] `services/service-registry` — Eureka up on 8761, dashboard reachable
- [ ] `services/identity-service` — every endpoint in §2.3, Flyway `V1`, RS256 + JWKS, refresh rotation with reuse detection, lockout
- [ ] `services/api-gateway` — all routes in §3.2, all five filters in §3.3, rate limiting, circuit breakers, CORS, WebSocket route
- [ ] `services/notification-service` — all six consumers, idempotency table, templates, endpoints in §4.5, DLT
- [ ] `pathayam.security.mode=dev` works in Identity and Notification with nothing else running
- [ ] `Dockerfile` per service (multi-stage: `maven:3.9-eclipse-temurin-21` build → `eclipse-temurin:21-jre-alpine` run)
- [ ] Every edge case A1–A50 has a test
- [ ] `mvn clean verify` green from a clean clone; JaCoCo ≥ 70% on service/domain classes
- [ ] `git log --format='%an <%ae>%n%b' | grep -iE 'claude|anthropic|co-authored|generated with'` prints nothing
