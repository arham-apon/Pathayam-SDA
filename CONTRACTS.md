# Pathayam — Frozen Cross-Service Contracts

**Status: FROZEN.** Nothing in this file may change without all four members agreeing. Every package file reproduces the slices it needs, so this document is the integrator's reference and the tie-breaker if two packages disagree.

---

## 1. Ports and databases

| Service | Owner | Port | Database | DB user |
|---|---|---|---|---|
| Service Registry (Eureka) | A | 8761 | — | — |
| API Gateway | A | 8080 | — | — |
| Identity Service | A | 8081 | `pathayam_identity` | `identity_user` |
| Notification Service | A | 8082 | `pathayam_notification` | `notification_user` |
| Rider Service | B | 8083 | `pathayam_rider` | `rider_user` |
| Driver Service | B | 8084 | `pathayam_driver` | `driver_user` |
| Matching Service | C | 8085 | `pathayam_matching` | `matching_user` |
| Trip Service | C | 8086 | `pathayam_trip` | `trip_user` |
| Payment Service | C | 8087 | `pathayam_payment` | `payment_user` |
| RAG Chatbot Service | D | 8000 | `pathayam_rag` | `rag_user` |
| Frontend | D | 3000 | — | — |
| PostgreSQL | infra | 5432 | — | — |
| Redis | infra | 6379 | — | — |
| RabbitMQ | infra | 5672 (AMQP) / 15672 (Management UI) | — | — |

Each DB user is granted rights on **its own database only**. Cross-database reads are prevented by permission, not by convention.

## 2. Identifiers, time, money, geography

- **All entity IDs are UUID v4**, serialised as lowercase canonical strings (`"3f8a1c22-9b5e-4a11-8f3d-0c7b2e1d4a90"`).
- **All timestamps are ISO-8601 UTC with a trailing `Z` and millisecond precision**: `"2026-08-14T10:15:30.123Z"`. Stored as `TIMESTAMPTZ`. Never store local time.
- **All money is `BigDecimal` / `NUMERIC(12,2)`, currency `BDT`, scale exactly 2, `RoundingMode.HALF_UP`.** Never `double`, never `float`. JSON serialises money as a **string**: `"142.50"`, not `142.5`.
- **Coordinates**: `latitude` ∈ [-90, 90], `longitude` ∈ [-180, 180], `double`, 6 decimal places when serialised.
- **Distance** uses the haversine formula with earth radius `6371.0088` km:

  ```
  φ1 = toRadians(lat1); φ2 = toRadians(lat2)
  Δφ = toRadians(lat2 - lat1); Δλ = toRadians(lon2 - lon1)
  a  = sin²(Δφ/2) + cos(φ1)·cos(φ2)·sin²(Δλ/2)
  d  = 2 · 6371.0088 · atan2(√a, √(1−a))     // kilometres
  ```

  Rounded to 3 decimal places wherever it appears in an API or event.

## 3. Fare rules (frozen constants)

Both Rider Service (advisory estimate) and Payment Service (binding charge) use these exact constants.

```
BASE_FARE            = 50.00 BDT
PER_KM               = 22.00 BDT
PER_MINUTE           =  2.00 BDT
MINIMUM_FARE         = 80.00 BDT
CANCELLATION_FEE     = 30.00 BDT   (charged only if cancelled at or after DRIVER_ARRIVED)
DEFAULT_SURGE        =  1.0
MAX_SURGE            =  3.0
```

```
subtotal = BASE_FARE + (PER_KM × distanceKm) + (PER_MINUTE × durationMinutes)
total    = max(MINIMUM_FARE, round(subtotal × surgeMultiplier, 2))
```

`durationMinutes` = `ceil(durationSeconds / 60)`. Rounding is applied **once**, at the end, `HALF_UP`.

## 4. Authentication

### 4.1 JWT

Algorithm **RS256**. Identity Service holds the private key and publishes the public key set at:

```
GET http://identity-service:8081/auth/.well-known/jwks.json
```

Access-token claims (exact keys):

```json
{
  "iss": "pathayam-identity",
  "sub": "8f2b1e40-5c31-4a9d-9b77-6e1c0a3d2f18",
  "aud": "pathayam",
  "iat": 1786000000,
  "exp": 1786000900,
  "jti": "0f1a2b3c-4d5e-6f70-8192-a3b4c5d6e7f8",
  "tokenType": "access",
  "roles": ["RIDER"],
  "email": "rider@example.com"
}
```

- `roles` ∈ `RIDER`, `DRIVER`, `ADMIN`. A user may hold more than one.
- Access-token TTL **900 s**. Refresh-token TTL **30 days**, `tokenType: "refresh"`, rotated on every use.
- Clock skew tolerance when validating: **60 s**.

### 4.2 Gateway header injection

The API Gateway **strips** every inbound `X-User-Id`, `X-User-Roles`, `X-User-Email`, and `X-Correlation-Id` header from the client request, then sets its own:

| Header | Value |
|---|---|
| `X-User-Id` | the JWT `sub` |
| `X-User-Roles` | comma-joined `roles`, e.g. `RIDER,DRIVER` |
| `X-User-Email` | the JWT `email` |
| `X-Correlation-Id` | the inbound value if present **and** a valid UUID, otherwise a fresh UUID |

Downstream services **also** validate the JWT independently (defence in depth). Never trust a header alone in production mode.

### 4.3 `dev` security mode

Every service reads `pathayam.security.mode`:

- `jwks` (default in Docker) — validate the `Authorization: Bearer <jwt>` against the JWKS URI; reject if absent or invalid; derive identity from claims.
- `dev` (local development and tests only) — skip JWT validation and take identity from `X-User-Id` / `X-User-Roles` directly. Reject with 401 if `X-User-Id` is missing.

This is what lets B, C, and D develop and test with no Identity Service running. It must never be the default in a deployed profile, and startup logs a `WARN` when it is active.

## 5. Error envelope (all Java services)

Every non-2xx response body:

```json
{
  "timestamp": "2026-08-14T10:15:30.123Z",
  "status": 400,
  "error": "VALIDATION_ERROR",
  "message": "pickupLatitude must be between -90 and 90",
  "path": "/riders/requests",
  "correlationId": "0f1a2b3c-4d5e-6f70-8192-a3b4c5d6e7f8"
}
```

Frozen `error` codes:

| Code | Status | Meaning |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Request body or params failed validation |
| `UNAUTHENTICATED` | 401 | Missing/invalid/expired token |
| `FORBIDDEN` | 403 | Authenticated but wrong role, or not the owner of the resource |
| `NOT_FOUND` | 404 | Resource does not exist |
| `CONFLICT` | 409 | Illegal state transition, duplicate, or optimistic-lock failure |
| `RATE_LIMITED` | 429 | Too many requests |
| `UPSTREAM_UNAVAILABLE` | 503 | Circuit open / dependency down |
| `INTERNAL_ERROR` | 500 | Anything unhandled — never leak stack traces |

## 6. The only two permitted synchronous service-to-service calls

Both have a fallback and neither creates a build-time dependency.

| Caller | Callee | Purpose | Fallback when unavailable |
|---|---|---|---|
| API Gateway (A) | any service | routing | Resilience4j circuit breaker → 503 `UPSTREAM_UNAVAILABLE` |
| RAG Service (D) | API Gateway (A) | live-data tools (`lookup_my_trips`, etc.) | Tool returns `{"error":"unavailable"}`; the assistant answers from the corpus only |

Everything else is RabbitMQ.

## 7. RabbitMQ

- **Broker:** RabbitMQ 3.13 with Management Plugin. AMQP 0-9-1 protocol.
- **AMQP port:** `5672`. Management UI: `15672`.
- **Docker hostname:** `rabbitmq`. Local: `localhost`.
- **Credentials:** `guest`/`guest` (demo only — set via env vars in production).
- **Exchange:** one durable topic exchange: `pathayam.events`. Every producer publishes to this exchange with a routing key equal to the event name.
- **Queues:** each consumer service declares its own durable queue, bound to `pathayam.events` with the routing key(s) it needs. Queue names follow the pattern `pathayam.<service>.<event>` (e.g. `pathayam.notification.ride.matched`).
- **Dead-letter handling:** each queue has `x-dead-letter-exchange=pathayam.events.dlx` configured. On exhausting retries, the message is routed to the DLX and lands on a per-queue DLQ named `pathayam.<service>.<event>.dlq`.
- **Acknowledgement:** manual (`AckMode.MANUAL` / `acknowledge-mode: manual`). A message is acked only after successful processing.
- **Retry:** 3 attempts with exponential backoff (1 s, 2 s, 4 s) via `spring-rabbit` retry interceptor. On the 3rd failure the listener rejects the message (`basicNack`, `requeue=false`) and it routes to the DLQ.
- **Exchanges and queues are declared via Spring `@Configuration` AMQP beans** in each service — not by a broker-side shell script. See the per-package configuration sections for the Spring AMQP bean declarations.
- **Ordering note:** AMQP queues deliver messages in FIFO order within a single queue. For events scoped to one aggregate (e.g., all trip events for `tripId` X), producers should publish to the same queue binding. Consumers must still guard against out-of-order delivery caused by retries and requeue. Use the monotonic status-ordinal guard documented in each package.

### 7.1 Event envelope (every message on every routing key)

```json
{
  "eventId": "b1e7c9a4-3f52-4d08-9a1b-6c2d8e0f4a37",
  "eventType": "ride.requested",
  "occurredAt": "2026-08-14T10:15:30.123Z",
  "version": 1,
  "correlationId": "0f1a2b3c-4d5e-6f70-8192-a3b4c5d6e7f8",
  "payload": { }
}
```

**Idempotency is mandatory.** Every consumer keeps a `processed_event (event_id UUID PRIMARY KEY, processed_at TIMESTAMPTZ)` table; it inserts the `eventId` inside the same transaction as its state change and skips the event (acks the message without re-processing) if the insert conflicts.

### 7.2 Routing Keys and Consumer Queues

| Routing Key | Producer | Consumer Queues |
|---|---|---|
| `pathayam.ride.requested` | Rider (B) | `pathayam.matching.ride.requested` |
| `pathayam.ride.cancelled` | Rider (B) | `pathayam.matching.ride.cancelled`, `pathayam.trip.ride.cancelled`, `pathayam.notification.ride.cancelled` |
| `pathayam.driver.availability.changed` | Driver (B) | `pathayam.matching.driver.availability.changed` |
| `pathayam.driver.location.updated` | Driver (B) | `pathayam.matching.driver.location.updated` |
| `pathayam.ride.matched` | Matching (C) | `pathayam.trip.ride.matched`, `pathayam.rider.ride.matched`, `pathayam.driver.ride.matched`, `pathayam.notification.ride.matched` |
| `pathayam.ride.no_driver_found` | Matching (C) | `pathayam.rider.ride.no_driver_found`, `pathayam.notification.ride.no_driver_found` |
| `pathayam.trip.status.changed` | Trip (C) | `pathayam.rider.trip.status.changed`, `pathayam.driver.trip.status.changed`, `pathayam.payment.trip.status.changed`, `pathayam.notification.trip.status.changed` |
| `pathayam.trip.rated` | Trip (C) | `pathayam.rider.trip.rated`, `pathayam.driver.trip.rated` |
| `pathayam.payment.settled` | Payment (C) | `pathayam.trip.payment.settled`, `pathayam.rider.payment.settled`, `pathayam.driver.payment.settled`, `pathayam.notification.payment.settled` |
| `pathayam.notification.requested` | any | `pathayam.notification.notification.requested` |

### 7.3 Payload schemas

**`ride.requested`**
```json
{
  "rideRequestId": "uuid", "riderId": "uuid",
  "pickupLatitude": 23.780636, "pickupLongitude": 90.419325, "pickupAddress": "Gulshan 1",
  "dropoffLatitude": 23.750890, "dropoffLongitude": 90.393500, "dropoffAddress": "Dhanmondi 27",
  "estimatedDistanceKm": 6.482, "estimatedFare": "222.60",
  "requestedAt": "2026-08-14T10:15:30.123Z"
}
```

**`ride.cancelled`**
```json
{ "rideRequestId": "uuid", "riderId": "uuid", "reason": "RIDER_CHANGED_MIND", "cancelledAt": "…Z" }
```

**`driver.availability.changed`**
```json
{ "driverId": "uuid", "status": "AVAILABLE", "vehicleType": "CAR",
  "rating": 4.72, "acceptanceRate": 0.88, "changedAt": "…Z" }
```
`status` ∈ `AVAILABLE`, `BUSY`, `OFFLINE`.

**`driver.location.updated`**
```json
{ "driverId": "uuid", "latitude": 23.780636, "longitude": 90.419325,
  "headingDegrees": 145.0, "speedKph": 32.4, "recordedAt": "…Z" }
```

**`ride.matched`**
```json
{ "rideRequestId": "uuid", "riderId": "uuid", "driverId": "uuid", "tripId": "uuid",
  "vehicleType": "CAR", "matchedAt": "…Z",
  "pickupLatitude": 23.780636, "pickupLongitude": 90.419325,
  "dropoffLatitude": 23.750890, "dropoffLongitude": 90.393500,
  "estimatedDistanceKm": 6.482, "estimatedFare": "222.60" }
```
`tripId` is generated by **Matching** so Trip Service can create the trip idempotently.

**`ride.no_driver_found`**
```json
{ "rideRequestId": "uuid", "riderId": "uuid", "attempts": 3, "decidedAt": "…Z" }
```

**`trip.status.changed`**
```json
{ "tripId": "uuid", "rideRequestId": "uuid", "riderId": "uuid", "driverId": "uuid",
  "previousStatus": "MATCHED", "status": "ONGOING",
  "distanceKm": 0.0, "durationSeconds": 0,
  "fare": null, "cancellationFee": null, "changedAt": "…Z" }
```
`fare` is non-null only when `status` is `COMPLETED`, `PAID`, or `PAYMENT_FAILED`. `cancellationFee` is non-null only on a `CANCELLED_*` status that incurred one.

**`trip.rated`**
```json
{ "tripId": "uuid", "raterId": "uuid", "rateeId": "uuid",
  "direction": "RIDER_TO_DRIVER", "score": 5, "comment": "Smooth ride", "ratedAt": "…Z" }
```
`direction` ∈ `RIDER_TO_DRIVER`, `DRIVER_TO_RIDER`. `score` ∈ 1..5.

**`payment.settled`**
```json
{ "paymentId": "uuid", "tripId": "uuid", "riderId": "uuid", "driverId": "uuid",
  "amount": "222.60", "currency": "BDT", "status": "SUCCEEDED",
  "method": "MOCK_CARD", "settledAt": "…Z" }
```
`status` ∈ `SUCCEEDED`, `FAILED`, `REFUNDED`.

**`notification.requested`**
```json
{ "userId": "uuid", "channel": "PUSH", "template": "RIDE_MATCHED",
  "title": "Driver on the way", "body": "Rahim is 3 minutes away",
  "data": { "tripId": "uuid" }, "requestedAt": "…Z" }
```
`channel` ∈ `PUSH`, `SMS`, `EMAIL`, `IN_APP`. `template` is free-form uppercase snake.

## 8. State machines

**RideRequest** (Rider Service, package B):
```
PENDING ──► MATCHED
        ├─► NO_DRIVER_FOUND
        └─► CANCELLED
(all terminal states are final)
```

**Trip** (Trip Service, package C):
```
MATCHED ──► DRIVER_ARRIVED ──► ONGOING ──► COMPLETED ──► PAID
   │              │                │            └──────► PAYMENT_FAILED ──► PAID
   │              │                │
   ├─► CANCELLED_BY_RIDER (fee only if from DRIVER_ARRIVED)
   ├─► CANCELLED_BY_DRIVER (no fee)
   └─► CANCELLED_BY_SYSTEM (no fee)

CANCELLED_BY_RIDER is legal from MATCHED, DRIVER_ARRIVED, ONGOING
CANCELLED_BY_DRIVER is legal from MATCHED, DRIVER_ARRIVED
CANCELLED_BY_SYSTEM is legal from MATCHED, DRIVER_ARRIVED, ONGOING
PAID, PAYMENT_FAILED→PAID, and all CANCELLED_* are terminal
```

**Driver availability** (Driver Service, package B):
```
OFFLINE ⇄ AVAILABLE ⇄ BUSY
BUSY ──► AVAILABLE (on trip terminal)
BUSY ──► OFFLINE is forbidden (409)
```

## 9. Gateway routes

| Path prefix | Target | Auth |
|---|---|---|
| `/auth/**` | identity-service:8081 | public |
| `/riders/**` | rider-service:8083 | `RIDER` |
| `/drivers/**` | driver-service:8084 | `DRIVER` |
| `/matching/**` | matching-service:8085 | `ADMIN` |
| `/trips/**` | trip-service:8086 | `RIDER` or `DRIVER` |
| `/payments/**` | payment-service:8087 | `RIDER` or `ADMIN` |
| `/notifications/**` | notification-service:8082 | any authenticated |
| `/assistant/**` | rag-service:8000 | any authenticated |
| `/ws/**` | driver-service:8084 (WebSocket) | any authenticated |

Public (no auth): `/auth/register`, `/auth/login`, `/auth/refresh`, `/auth/.well-known/jwks.json`, every `/actuator/health`.

## 10. Frontend ↔ backend contract summary (package D)

The frontend only ever talks to the gateway at `NEXT_PUBLIC_API_BASE` (default `http://localhost:8080`). The full endpoint list it consumes is in [arham_ibrahim_khan.md](arham_ibrahim_khan.md) §4, and the mock backend implements exactly that list.
