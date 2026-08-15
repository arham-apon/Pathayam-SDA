# Package C — Ride Core (Matching, Trip, Payment)

**Owner:** Mustain Billah Taj (220042166)
**Project:** Pathayam — microservice ride-sharing platform
**Services you own:** Matching Service (8085), Trip Service (8086), Payment Service (8087)
**Databases you own:** `pathayam_matching`, `pathayam_trip`, `pathayam_payment`

> This file is self-contained. Every schema, endpoint, event payload, formula, edge case, and test case you need is below. You never run another package's service — you drive your consumers by publishing canned events onto a Testcontainers RabbitMQ.

This is the heart of the system: the saga that turns a ride request into a paid trip. It is also where every distributed-systems interview question lives — double assignment, lost updates, compensation, idempotency. Build it carefully.

---

## 0. Ground rules

1. **Java 21, Spring Boot 3.3.4, Spring Cloud 2023.0.3, Maven.** Do not change these versions.
2. Three Maven modules under `services/`: `matching-service`, `trip-service`, `payment-service`. Separate `pom.xml`, `Dockerfile`, Flyway migrations, and database each. **No shared jar between them** — they must be able to fail and deploy independently.
3. **All money is `BigDecimal` / `NUMERIC(12,2)`, currency `BDT`, scale exactly 2, `RoundingMode.HALF_UP`, JSON-serialised as a string** (`"244.60"`). `double` for money is an automatic defect.
4. **All timestamps `TIMESTAMPTZ` UTC**, ISO-8601 with `Z` and milliseconds.
5. **All IDs UUID v4**, lowercase canonical.
6. Packages: `com.pathayam.matching`, `com.pathayam.trip`, `com.pathayam.payment`.
7. `ddl-auto=validate`, Flyway owns the schema. `open-in-view=false`.
8. **Git:** `git config user.name "Mustain Billah Taj"` + your student email. No `Co-Authored-By` trailer, no AI/assistant name, no "Generated with", no robot emoji anywhere in the repository. Do not commit `.claude/`, `CLAUDE.md`, or chat transcripts. Conventional Commits. Branches: `mbt/<service>/<topic>`.

---

## 1. Frozen contract slices

### 1.1 Security mode

All three services:
```yaml
pathayam:
  security:
    mode: ${PATHAYAM_SECURITY_MODE:jwks}    # jwks | dev
    jwks-uri: ${JWKS_URI:http://localhost:8081/auth/.well-known/jwks.json}
```
`dev` takes identity from `X-User-Id` / `X-User-Roles` and skips JWT validation. Build and test everything in `dev`. Identity **never** comes from a request body on a non-admin route.

### 1.2 Error envelope

```json
{ "timestamp":"2026-08-14T10:15:30.123Z","status":409,"error":"CONFLICT",
  "message":"Cannot start a trip that is not in DRIVER_ARRIVED","path":"/trips/…/start",
  "correlationId":"0f1a2b3c-4d5e-6f70-8192-a3b4c5d6e7f8" }
```
Codes: `VALIDATION_ERROR` 400, `UNAUTHENTICATED` 401, `FORBIDDEN` 403, `NOT_FOUND` 404, `CONFLICT` 409, `RATE_LIMITED` 429, `UPSTREAM_UNAVAILABLE` 503, `INTERNAL_ERROR` 500.

### 1.3 Haversine — frozen (identical in all three services)

```java
private static final double EARTH_RADIUS_KM = 6371.0088;
public static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
    double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
    double dp = Math.toRadians(lat2 - lat1), dl = Math.toRadians(lon2 - lon1);
    double a = Math.sin(dp/2)*Math.sin(dp/2) + Math.cos(p1)*Math.cos(p2)*Math.sin(dl/2)*Math.sin(dl/2);
    return 2 * EARTH_RADIUS_KM * Math.atan2(Math.sqrt(a), Math.sqrt(1-a));
}
```
Round to 3 dp in any API response or event payload.

### 1.4 Fare — frozen constants (Payment Service is authoritative)

```
BASE_FARE = 50.00   PER_KM = 22.00   PER_MINUTE = 2.00
MINIMUM_FARE = 80.00   CANCELLATION_FEE = 30.00
DEFAULT_SURGE = 1.0   MAX_SURGE = 3.0

durationMinutes = ceil(durationSeconds / 60)
subtotal = BASE_FARE + (PER_KM × distanceKm) + (PER_MINUTE × durationMinutes)
total    = max(MINIMUM_FARE, round(subtotal × surge, 2))     // HALF_UP, once, at the end
```

Rider Service (package B) computes an advisory estimate with the same constants. **Your number is the binding one.** They will differ, and that is correct — the estimate uses straight-line distance and an assumed speed; you use the actual route and clock.

### 1.5 RabbitMQ (AMQP 0-9-1)

Broker: RabbitMQ 3.13. Connection via `RABBITMQ_HOST` (default `localhost`) and `RABBITMQ_PORT` (default `5672`).

Exchange: `pathayam.events` (durable, topic type). Declare it and your queues on startup via Spring AMQP `@Configuration` beans.

**Consumer queues — never shared:** `pathayam.matching.*`, `pathayam.trip.*`, `pathayam.payment.*`.

Envelope on every message:
```json
{ "eventId":"uuid","eventType":"ride.matched","occurredAt":"…Z","version":1,
  "correlationId":"uuid","payload":{ } }
```
Routing key = the event name (e.g. `pathayam.ride.matched`).

**You produce** (publish to `pathayam.events` with these routing keys):

| Routing Key | From |
|---|---|
| `pathayam.ride.matched` | Matching |
| `pathayam.ride.no_driver_found` | Matching |
| `pathayam.trip.status.changed` | Trip |
| `pathayam.trip.rated` | Trip |
| `pathayam.payment.settled` | Payment |

**You consume** (bind durable queues to `pathayam.events`):

| Routing Key | Queue | Consumer | Purpose |
|---|---|---|---|
| `pathayam.ride.requested` | `pathayam.matching.ride.requested` | Matching | start a dispatch attempt |
| `pathayam.ride.cancelled` | `pathayam.matching.ride.cancelled` / `pathayam.trip.ride.cancelled` | Matching, Trip | abandon dispatch / cancel a just-created trip |
| `pathayam.driver.availability.changed` | `pathayam.matching.driver.availability.changed` | Matching | maintain the driver read model |
| `pathayam.driver.location.updated` | `pathayam.matching.driver.location.updated` | Matching | maintain the driver read model |
| `pathayam.ride.matched` | `pathayam.trip.ride.matched` | Trip | create the trip |
| `pathayam.trip.status.changed` | `pathayam.payment.trip.status.changed` | Payment | charge on `COMPLETED`, fee on `CANCELLED_*` |
| `pathayam.payment.settled` | `pathayam.trip.payment.settled` | Trip | move the trip to `PAID` or `PAYMENT_FAILED` |

Payloads you consume — reproduce exactly:
```json
// ride.requested
{ "rideRequestId":"uuid","riderId":"uuid",
  "pickupLatitude":23.780636,"pickupLongitude":90.419325,"pickupAddress":"Gulshan 1",
  "dropoffLatitude":23.750890,"dropoffLongitude":90.393500,"dropoffAddress":"Dhanmondi 27",
  "estimatedDistanceKm":6.482,"estimatedFare":"222.60","requestedAt":"…Z" }

// ride.cancelled
{ "rideRequestId":"uuid","riderId":"uuid","reason":"RIDER_CHANGED_MIND","cancelledAt":"…Z" }

// driver.availability.changed
{ "driverId":"uuid","status":"AVAILABLE","vehicleType":"CAR",
  "rating":4.72,"acceptanceRate":0.88,"changedAt":"…Z" }

// driver.location.updated
{ "driverId":"uuid","latitude":23.780636,"longitude":90.419325,
  "headingDegrees":145.0,"speedKph":32.4,"recordedAt":"…Z" }
```

**Idempotency is mandatory on every consumer.** In the same transaction as the state change, `INSERT INTO processed_event(event_id) VALUES (?)`; a duplicate-key violation means already handled — ack the AMQP message and return. Without this, a redelivery charges a rider twice.

Spring AMQP configuration (all three services):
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

Dead-letter handling: each queue is declared with `x-dead-letter-exchange=pathayam.events.dlx`. After 3 failed attempts (exponential backoff 1 s, 2 s, 4 s), the listener rejects the message (`basicNack`, `requeue=false`) and it routes to the DLQ (e.g. `pathayam.matching.ride.requested.dlq`). Add `JsonParseException` and `IllegalArgumentException` as non-retryable.

### 1.6 Transactional outbox (all three services)

Never publish to RabbitMQ in the same code path as a database write without an outbox. Insert the domain row and an `outbox` row in one transaction; a `@Scheduled(fixedDelay=500)` poller publishes unpublished rows to the `pathayam.events` exchange (with the routing key stored in the outbox row) using `SELECT … FOR UPDATE SKIP LOCKED` and stamps `published_at`.

```sql
CREATE TABLE outbox (
    id             UUID PRIMARY KEY,
    aggregate_id   UUID         NOT NULL,
    topic          VARCHAR(80)  NOT NULL,
    event_type     VARCHAR(60)  NOT NULL,
    payload        JSONB        NOT NULL,
    correlation_id UUID         NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at   TIMESTAMPTZ
);
CREATE INDEX ix_outbox_unpublished ON outbox(created_at) WHERE published_at IS NULL;

CREATE TABLE processed_event (
    event_id     UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
```
Both tables go in all three databases.

---

## 2. Matching Service — port 8085, database `pathayam_matching`

### 2.1 Responsibilities

Maintain a **CQRS read model** of driver availability and location, fed entirely by RabbitMQ AMQP queue consumers. On a ride request, score candidates, offer the ride to the best one, handle accept/reject/timeout, retry with the next candidate, and finally emit either `ride.matched` or `ride.no_driver_found`.

**The design decision that matters (and fixes a defect in the original proposal):** the proposal had Matching call Driver Service synchronously to check availability. That puts another team's service in your critical path — its latency is your latency, its downtime is your downtime, and you cannot build until they ship. Instead you keep your own projection, updated by events. You depend on nobody at build time and you stay up when Driver Service is down.

### 2.2 Schema (`V1__matching_init.sql`)

```sql
-- CQRS read model. Never written by an HTTP request; only by RabbitMQ AMQP queue consumers.
CREATE TABLE driver_projection (
    driver_id        UUID PRIMARY KEY,
    status           VARCHAR(12) NOT NULL,      -- AVAILABLE|BUSY|OFFLINE|RESERVED
    vehicle_type     VARCHAR(20),
    rating           NUMERIC(3,2),
    acceptance_rate  NUMERIC(4,3),
    latitude         DOUBLE PRECISION,
    longitude        DOUBLE PRECISION,
    location_at      TIMESTAMPTZ,
    availability_at  TIMESTAMPTZ,
    reserved_until   TIMESTAMPTZ,
    version          BIGINT      NOT NULL DEFAULT 0,
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_dp_status CHECK (status IN ('AVAILABLE','BUSY','OFFLINE','RESERVED')),
    CONSTRAINT ck_dp_lat CHECK (latitude  IS NULL OR latitude  BETWEEN -90  AND 90),
    CONSTRAINT ck_dp_lon CHECK (longitude IS NULL OR longitude BETWEEN -180 AND 180)
);
CREATE INDEX ix_dp_available_bbox ON driver_projection(latitude, longitude) WHERE status = 'AVAILABLE';

CREATE TABLE match_requests (
    id                    UUID PRIMARY KEY,       -- equals rideRequestId
    rider_id              UUID         NOT NULL,
    status                VARCHAR(20)  NOT NULL,  -- SEARCHING|MATCHED|NO_DRIVER_FOUND|ABANDONED
    pickup_latitude       DOUBLE PRECISION NOT NULL,
    pickup_longitude      DOUBLE PRECISION NOT NULL,
    dropoff_latitude      DOUBLE PRECISION NOT NULL,
    dropoff_longitude     DOUBLE PRECISION NOT NULL,
    pickup_address        VARCHAR(255),
    dropoff_address       VARCHAR(255),
    estimated_distance_km NUMERIC(9,3) NOT NULL,
    estimated_fare        NUMERIC(12,2) NOT NULL,
    attempts              INT          NOT NULL DEFAULT 0,
    matched_driver_id     UUID,
    trip_id               UUID,
    next_attempt_at       TIMESTAMPTZ,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    resolved_at           TIMESTAMPTZ,
    version               BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_mr_status CHECK (status IN ('SEARCHING','MATCHED','NO_DRIVER_FOUND','ABANDONED'))
);
CREATE INDEX ix_mr_searching ON match_requests(next_attempt_at) WHERE status = 'SEARCHING';

CREATE TABLE match_offers (
    id                UUID PRIMARY KEY,
    match_request_id  UUID        NOT NULL REFERENCES match_requests(id) ON DELETE CASCADE,
    driver_id         UUID        NOT NULL,
    attempt_number    INT         NOT NULL,
    score             NUMERIC(8,4) NOT NULL,
    distance_km       NUMERIC(9,3) NOT NULL,
    status            VARCHAR(12) NOT NULL,      -- OFFERED|ACCEPTED|REJECTED|EXPIRED
    offered_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at        TIMESTAMPTZ NOT NULL,
    responded_at      TIMESTAMPTZ,
    CONSTRAINT ck_mo_status CHECK (status IN ('OFFERED','ACCEPTED','REJECTED','EXPIRED')),
    CONSTRAINT uq_mo_attempt UNIQUE (match_request_id, attempt_number)
);
-- A driver may hold at most one live offer at a time. Database-enforced.
CREATE UNIQUE INDEX uq_one_live_offer_per_driver ON match_offers(driver_id) WHERE status = 'OFFERED';
CREATE INDEX ix_mo_expiring ON match_offers(expires_at) WHERE status = 'OFFERED';

CREATE TABLE match_history (
    id               BIGSERIAL PRIMARY KEY,
    match_request_id UUID        NOT NULL,
    driver_id        UUID,
    event            VARCHAR(30) NOT NULL,       -- OFFERED|ACCEPTED|REJECTED|EXPIRED|NO_CANDIDATES|RESOLVED
    detail           VARCHAR(255),
    logged_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

`uq_one_live_offer_per_driver` and `ix_mo_expiring` are the two indexes that make the whole thing correct: the first prevents a driver holding two offers, the second lets the sweeper find expiries without a table scan.

### 2.3 Read-model consumers

**`driver.availability.changed`** → upsert `driver_projection`:
```sql
INSERT INTO driver_projection (driver_id,status,vehicle_type,rating,acceptance_rate,availability_at,updated_at)
VALUES (:id,:status,:type,:rating,:acc,:changedAt,now())
ON CONFLICT (driver_id) DO UPDATE
   SET status = EXCLUDED.status, vehicle_type = EXCLUDED.vehicle_type,
       rating = EXCLUDED.rating, acceptance_rate = EXCLUDED.acceptance_rate,
       availability_at = EXCLUDED.availability_at, updated_at = now()
 WHERE driver_projection.availability_at IS NULL
    OR driver_projection.availability_at <= EXCLUDED.availability_at;
```
The trailing `WHERE` clause discards **out-of-order** events. Without it, a replayed old `OFFLINE` overwrites a newer `AVAILABLE` and a live driver disappears from matching.

Special case: if the incoming status is `AVAILABLE` or `OFFLINE` and the local row is `RESERVED`, **do not clobber `RESERVED`** unless the incoming `availability_at` is later than `reserved_until`. `RESERVED` is your local, in-flight state; the Driver Service does not know about it.

**`driver.location.updated`** → same upsert on the location columns, guarded by `location_at <= EXCLUDED.location_at`.

**`ride.requested`** → insert a `match_requests` row `status='SEARCHING'`, `attempts=0`, `next_attempt_at=now()`. Do not dispatch inline in the consumer; let the dispatcher (§2.4) pick it up. Keeping the consumer short means a slow dispatch never blocks the partition.

**`ride.cancelled`** → if the request is `SEARCHING`, set `ABANDONED`, expire any live offer, and release any `RESERVED` driver back to `AVAILABLE`. If it is already `MATCHED`, ignore (Trip Service owns the cancellation from there).

### 2.4 The dispatcher

A `@Scheduled(fixedDelay = 1000)` job:

```
1. SELECT * FROM match_requests
   WHERE status = 'SEARCHING' AND next_attempt_at <= now()
   ORDER BY created_at LIMIT 20 FOR UPDATE SKIP LOCKED;

2. For each request:
   a. If attempts >= MAX_ATTEMPTS (3): status = 'NO_DRIVER_FOUND',
      resolved_at = now(), outbox → ride.no_driver_found. Continue.
   b. Find candidates (§2.5). Exclude drivers already offered this request
      (any row in match_offers for this match_request_id).
   c. No candidates: attempts += 1, next_attempt_at = now() + 5s. Continue.
   d. Take the top-scoring candidate and RESERVE it (§2.6).
      Reservation failed (lost the race): try the next candidate; if the list
      is exhausted, treat as (c).
   e. Insert match_offers (status='OFFERED', expires_at = now() + 15s),
      attempts += 1, log OFFERED.
```

`MAX_ATTEMPTS = 3`, `OFFER_TIMEOUT = 15s`, `RETRY_BACKOFF = 5s` — all in configuration under `pathayam.matching.*`, not inline constants.

**The expiry sweeper** — a second `@Scheduled(fixedDelay = 1000)`:
```
UPDATE match_offers SET status='EXPIRED', responded_at=now()
WHERE status='OFFERED' AND expires_at <= now()
RETURNING id, match_request_id, driver_id;
```
For each expired offer: release the driver reservation (`RESERVED` → `AVAILABLE` if `reserved_until` has passed), set the request's `next_attempt_at = now()`, and log `EXPIRED`.

**Why `expires_at` is a database column and not an in-memory timer (fixes a defect in the proposal):** an in-memory `ScheduledFuture` dies with the process. Restart the service with three offers pending and those three rides hang forever with no owner. A column plus a sweeper is restart-safe by construction.

### 2.5 Candidate query and scoring

```sql
SELECT driver_id, rating, acceptance_rate, latitude, longitude
FROM driver_projection
WHERE status = 'AVAILABLE'
  AND location_at > now() - INTERVAL '60 seconds'
  AND latitude  BETWEEN :minLat AND :maxLat
  AND longitude BETWEEN :minLon AND :maxLon
  AND driver_id NOT IN (SELECT driver_id FROM match_offers WHERE match_request_id = :mrId)
LIMIT 200;
```
Bounding box from `radiusKm = 3` (config `pathayam.matching.search-radius-km`), expanding to 5 then 8 on attempts 2 and 3:
```
latDelta = radiusKm / 111.32
lonDelta = radiusKm / (111.32 * cos(toRadians(pickupLatitude)))   // clamp to 180 when |lat| > 89
```

Filter the ≤200 rows by exact haversine ≤ `radiusKm`, then score:

```
score = 0.60 × (1 − min(distanceKm, radiusKm) / radiusKm)
      + 0.25 × ((rating − 1.0) / 4.0)          // rating ∈ [1,5] → [0,1]
      + 0.15 × acceptanceRate
```
Higher is better. Null `rating` → treat as 4.5. Null `acceptanceRate` → treat as 1.0. Weights in configuration. Sort descending; ties broken by `distanceKm` ascending, then `driver_id` ascending so the ordering is **deterministic** — a non-deterministic tie-break makes the test flaky and the bug unreproducible.

The 60-second location-freshness filter matters: a driver whose phone died an hour ago is still `AVAILABLE` in the projection but is not there.

### 2.6 Driver reservation — the double-assignment fix

This is the single most important piece of concurrency control in the project (Plan §6 #4).

```sql
UPDATE driver_projection
   SET status = 'RESERVED', reserved_until = now() + INTERVAL '15 seconds',
       version = version + 1, updated_at = now()
 WHERE driver_id = :driverId
   AND status = 'AVAILABLE'
   AND version = :expectedVersion;
```

Check the affected row count:
- `1` → you own this driver; proceed to create the offer.
- `0` → another dispatcher thread (or another request) took them, or the row changed underneath you. **Move on to the next candidate.** Do not retry the same driver, do not throw.

A read-then-write (`SELECT status; if AVAILABLE then UPDATE`) is a **lost update**: two threads both read `AVAILABLE`, both write `RESERVED`, both create offers, and one rider watches a driver who is already carrying someone else. The single conditional `UPDATE` is atomic in Postgres and cannot lose.

Belt and braces: `uq_one_live_offer_per_driver` makes the second offer insert fail even if the reservation logic is ever broken.

Reservations expire. A third sweeper clears them:
```sql
UPDATE driver_projection SET status='AVAILABLE', reserved_until=NULL, version=version+1
WHERE status='RESERVED' AND reserved_until <= now();
```
Without this, a crash between reserving and offering leaks a driver out of the pool permanently.

### 2.7 Endpoints

Base `/matching`. `ADMIN` only, except the two driver-response endpoints.

| Method | Path | Role | Behaviour |
|---|---|---|---|
| `POST` | `/matching/offers/{offerId}/accept` | `DRIVER` | §2.8 |
| `POST` | `/matching/offers/{offerId}/reject` | `DRIVER` | Sets `REJECTED`, releases the reservation, sets `next_attempt_at = now()`. `204`. |
| `GET` | `/matching/offers/mine` | `DRIVER` | The caller's live `OFFERED` rows with `expiresAt` and pickup details. |
| `GET` | `/matching/requests/{id}` | `ADMIN` | Request + its offers + history. |
| `GET` | `/matching/drivers/available` | `ADMIN` | Projection snapshot, for the demo. |
| `POST` | `/matching/requests/{id}/retry` | `ADMIN` | Force `NO_DRIVER_FOUND` back to `SEARCHING`, `attempts=0`. |

The driver-facing endpoints are why the driver id must come from the token, never the body: otherwise any driver can accept any other driver's offer.

### 2.8 Accept — the transaction that emits `ride.matched`

One `@Transactional` method. Order matters:

```
1. SELECT the offer FOR UPDATE. Not found → 404.
2. offer.driverId != caller → 404 (not 403 — 403 confirms the offer exists).
3. offer.status != 'OFFERED' → 409 ("Offer already <status>").
4. offer.expiresAt <= now() → mark EXPIRED, release reservation, → 409 ("Offer expired").
5. SELECT the match_request FOR UPDATE.
   status != 'SEARCHING' → mark the offer EXPIRED, release, → 409.
   (This is the cancelled-in-flight case: the rider cancelled between the offer
    and the accept. Must not produce a match.)
6. tripId = UUID.randomUUID()
7. offer  → ACCEPTED, responded_at = now()
   request→ MATCHED, matched_driver_id, trip_id = tripId, resolved_at = now()
   driver_projection → status='BUSY', reserved_until=NULL, version+1
8. Insert an outbox row → pathayam.ride.matched, key = rideRequestId.
9. Log ACCEPTED + RESOLVED to match_history.
10. Return 200 { "tripId": "...", "rideRequestId": "...", "acceptedAt": "...Z" }
```

**Matching generates `tripId`, not Trip Service.** This is deliberate: it makes Trip Service's creation idempotent (it can `INSERT … ON CONFLICT (id) DO NOTHING`) and it lets Matching tell the driver which trip to open without a round trip. If Trip Service generated it, a duplicate `ride.matched` would create two trips for one ride.

`ride.matched` payload (frozen):
```json
{ "rideRequestId":"uuid","riderId":"uuid","driverId":"uuid","tripId":"uuid",
  "vehicleType":"CAR","matchedAt":"…Z",
  "pickupLatitude":23.780636,"pickupLongitude":90.419325,
  "dropoffLatitude":23.750890,"dropoffLongitude":90.393500,
  "estimatedDistanceKm":6.482,"estimatedFare":"222.60" }
```

`ride.no_driver_found` payload:
```json
{ "rideRequestId":"uuid","riderId":"uuid","attempts":3,"decidedAt":"…Z" }
```

---

## 3. Trip Service — port 8086, database `pathayam_trip`

### 3.1 Responsibilities

Own the trip lifecycle, the state machine and its guards, route/distance/duration accumulation, ratings, and the **saga orchestration** with Payment.

### 3.2 State machine — frozen

```
MATCHED ──► DRIVER_ARRIVED ──► ONGOING ──► COMPLETED ──► PAID
   │              │                │            └──────► PAYMENT_FAILED ──► PAID
   ├─► CANCELLED_BY_RIDER    (legal from MATCHED, DRIVER_ARRIVED, ONGOING)
   ├─► CANCELLED_BY_DRIVER   (legal from MATCHED, DRIVER_ARRIVED)
   └─► CANCELLED_BY_SYSTEM   (legal from MATCHED, DRIVER_ARRIVED, ONGOING)

Terminal: PAID, CANCELLED_BY_RIDER, CANCELLED_BY_DRIVER, CANCELLED_BY_SYSTEM
```

Rules:
- `CANCELLED_BY_DRIVER` from `ONGOING` is **forbidden** (409). A driver cannot abandon a rider mid-journey through the API; that is an operational incident, not a state transition.
- Cancellation fee is charged **only** for `CANCELLED_BY_RIDER` from `DRIVER_ARRIVED` or `ONGOING`. Not from `MATCHED` (the driver has not arrived), never for `CANCELLED_BY_DRIVER` or `CANCELLED_BY_SYSTEM`.
- `COMPLETED` is legal only from `ONGOING`.
- Every transition writes a `trip_status_history` row and an outbox `trip.status.changed`.

Implement as an explicit `Map<TripStatus, Set<TripStatus>>` of legal transitions plus a guard method, not as a chain of `if`s scattered across controllers. One place to read, one place to test.

### 3.3 Schema (`V1__trip_init.sql`)

```sql
CREATE TABLE trips (
    id                    UUID PRIMARY KEY,           -- supplied by Matching
    ride_request_id       UUID         NOT NULL,
    rider_id              UUID         NOT NULL,
    driver_id             UUID         NOT NULL,
    status                VARCHAR(24)  NOT NULL,
    vehicle_type          VARCHAR(20),
    pickup_latitude       DOUBLE PRECISION NOT NULL,
    pickup_longitude      DOUBLE PRECISION NOT NULL,
    dropoff_latitude      DOUBLE PRECISION NOT NULL,
    dropoff_longitude     DOUBLE PRECISION NOT NULL,
    estimated_distance_km NUMERIC(9,3),
    estimated_fare        NUMERIC(12,2),
    distance_km           NUMERIC(9,3) NOT NULL DEFAULT 0,
    duration_seconds      INT          NOT NULL DEFAULT 0,
    fare                  NUMERIC(12,2),
    cancellation_fee      NUMERIC(12,2),
    cancel_reason         VARCHAR(60),
    payment_id            UUID,
    matched_at            TIMESTAMPTZ  NOT NULL,
    arrived_at            TIMESTAMPTZ,
    started_at            TIMESTAMPTZ,
    ended_at              TIMESTAMPTZ,
    version               BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_trip_status CHECK (status IN
      ('MATCHED','DRIVER_ARRIVED','ONGOING','COMPLETED','PAID','PAYMENT_FAILED',
       'CANCELLED_BY_RIDER','CANCELLED_BY_DRIVER','CANCELLED_BY_SYSTEM')),
    CONSTRAINT ck_trip_distance CHECK (distance_km >= 0),
    CONSTRAINT ck_trip_duration CHECK (duration_seconds >= 0)
);
CREATE UNIQUE INDEX uq_trip_ride_request ON trips(ride_request_id);
CREATE INDEX ix_trips_rider  ON trips(rider_id,  matched_at DESC);
CREATE INDEX ix_trips_driver ON trips(driver_id, matched_at DESC);
-- A driver can have at most one non-terminal trip.
CREATE UNIQUE INDEX uq_driver_active_trip ON trips(driver_id)
  WHERE status IN ('MATCHED','DRIVER_ARRIVED','ONGOING');

CREATE TABLE trip_status_history (
    id             BIGSERIAL PRIMARY KEY,
    trip_id        UUID        NOT NULL REFERENCES trips(id) ON DELETE CASCADE,
    from_status    VARCHAR(24),
    to_status      VARCHAR(24) NOT NULL,
    actor_id       UUID,
    actor_role     VARCHAR(12),          -- RIDER|DRIVER|SYSTEM
    reason         VARCHAR(120),
    changed_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_tsh_trip ON trip_status_history(trip_id, changed_at);

CREATE TABLE trip_route_points (
    id          BIGSERIAL PRIMARY KEY,
    trip_id     UUID        NOT NULL REFERENCES trips(id) ON DELETE CASCADE,
    latitude    DOUBLE PRECISION NOT NULL,
    longitude   DOUBLE PRECISION NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_trp_lat CHECK (latitude  BETWEEN -90  AND 90),
    CONSTRAINT ck_trp_lon CHECK (longitude BETWEEN -180 AND 180)
);
CREATE INDEX ix_trp_trip_time ON trip_route_points(trip_id, recorded_at);

CREATE TABLE trip_ratings (
    id         UUID PRIMARY KEY,
    trip_id    UUID        NOT NULL REFERENCES trips(id) ON DELETE CASCADE,
    rater_id   UUID        NOT NULL,
    ratee_id   UUID        NOT NULL,
    direction  VARCHAR(20) NOT NULL,    -- RIDER_TO_DRIVER | DRIVER_TO_RIDER
    score      SMALLINT    NOT NULL,
    comment    VARCHAR(500),
    rated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_rating_score     CHECK (score BETWEEN 1 AND 5),
    CONSTRAINT ck_rating_direction CHECK (direction IN ('RIDER_TO_DRIVER','DRIVER_TO_RIDER')),
    CONSTRAINT uq_rating_once UNIQUE (trip_id, direction)
);
```

`uq_trip_ride_request` makes duplicate `ride.matched` harmless. `uq_driver_active_trip` is the last line of defence against double assignment — even if Matching's reservation is broken, the second trip insert fails at the database.

### 3.4 Endpoints

Base `/trips`.

| Method | Path | Role | Behaviour |
|---|---|---|---|
| `GET` | `/trips/{id}` | rider or driver of that trip | Full detail. `404` if the caller is neither. |
| `GET` | `/trips/mine` | `RIDER` or `DRIVER` | Paginated, filtered by whichever side the caller is on. |
| `GET` | `/trips/{id}/history` | participant | `trip_status_history` rows, ascending. |
| `GET` | `/trips/{id}/route` | participant | Route points, ascending. |
| `POST` | `/trips/{id}/arrive` | `DRIVER` (that trip's) | `MATCHED` → `DRIVER_ARRIVED`, `arrived_at = now()`. |
| `POST` | `/trips/{id}/start` | `DRIVER` | `DRIVER_ARRIVED` → `ONGOING`, `started_at = now()`. |
| `POST` | `/trips/{id}/complete` | `DRIVER` | `ONGOING` → `COMPLETED` (§3.6). |
| `POST` | `/trips/{id}/cancel` | `RIDER` or `DRIVER` | Body `{"reason":"…"}`. §3.7. |
| `POST` | `/trips/{id}/route-points` | `DRIVER` | Batch of ≤100 points; accumulates distance (§3.5). `204`. |
| `POST` | `/trips/{id}/rate` | participant | §3.8. |
| `GET` | `/trips/{id}/rating` | participant | Both directions if present. |

Every endpoint resolves the caller from the token/`X-User-Id` and checks participation. **Return `404`, never `403`, when the caller is not a participant** — a `403` confirms the trip id is real, which is an information leak.

### 3.5 Route accumulation

```json
POST /trips/{id}/route-points
{ "points": [ { "latitude":23.7801,"longitude":90.4194,"recordedAt":"…Z" }, … ] }
```

Rules:
- Only legal when the trip is `ONGOING` → else `409`.
- Max 100 points per call → else `400`.
- Sort by `recordedAt` ascending before processing; **discard any point not newer than the last stored point** for that trip (clients retry and reorder).
- `distance_km += haversine(previousPoint, thisPoint)` for each accepted point, using the trip's last stored point as the seed. Store the running total, rounded to 3 dp on write.
- **Discard implausible jumps:** if a segment implies more than 200 km/h, skip that segment's distance (keep the point for the route line but do not add its distance). GPS drift in a tunnel otherwise adds kilometres of phantom fare, which is a real money bug.
- `duration_seconds` is derived at completion as `ended_at − started_at`, **not** accumulated from pings. Deriving it from wall-clock is both simpler and impossible to inflate with duplicate pings.

### 3.6 Complete — the saga's first step

```
1. SELECT the trip FOR UPDATE. status != 'ONGOING' → 409.
2. Caller must be the trip's driver → else 404.
3. ended_at = now(); duration_seconds = max(0, ended_at − started_at) in seconds.
4. If distance_km == 0 (no route points were ever sent), fall back to
   estimated_distance_km. A zero-distance completed trip would charge the
   minimum fare for a 20 km ride.
5. status = 'COMPLETED'
6. outbox → trip.status.changed { status:"COMPLETED", distanceKm, durationSeconds,
   fare: null, cancellationFee: null }
7. 200 with the trip body.
```

`fare` is **null** here. Trip Service does not compute fares — Payment Service does, on the `COMPLETED` event, and reports back via `payment.settled`. Keeping the money in one service means one place to audit.

### 3.7 Cancel

```json
POST /trips/{id}/cancel
{ "reason": "RIDER_CHANGED_MIND" }
```

```
1. SELECT FOR UPDATE. Caller must be a participant → else 404.
2. Determine the target status from the caller's role:
   rider  → CANCELLED_BY_RIDER
   driver → CANCELLED_BY_DRIVER
3. Guard the transition (§3.2). Illegal → 409 with the current status in the message.
4. cancellation_fee = CANCELLATION_FEE (30.00) if
      target == CANCELLED_BY_RIDER AND current IN (DRIVER_ARRIVED, ONGOING)
   else null.
5. status = target, ended_at = now(), cancel_reason = reason.
6. outbox → trip.status.changed with cancellationFee set (or null).
7. 200.
```

Package B's Driver Service frees the driver when it sees this event. You do not call them.

### 3.8 Rating

```json
POST /trips/{id}/rate
{ "score": 5, "comment": "Smooth ride" }
```

- Legal only when the trip is `COMPLETED`, `PAID`, or `PAYMENT_FAILED` → else `409`. You cannot rate a ride that has not happened.
- Direction is derived from the caller's role, never from the body.
- `score` 1..5 integer → else `400`. `comment` ≤ 500 chars, optional.
- `uq_rating_once` gives `409` on a second rating in the same direction. **Ratings are immutable** — no `PUT`, no edit. Editable ratings mean a rider can be pressured into changing one.
- Outbox → `trip.rated`:
  ```json
  { "tripId":"uuid","raterId":"uuid","rateeId":"uuid",
    "direction":"RIDER_TO_DRIVER","score":5,"comment":"Smooth ride","ratedAt":"…Z" }
  ```

### 3.9 Consumers

**`ride.matched`** → create the trip:
```sql
INSERT INTO trips (id, ride_request_id, rider_id, driver_id, status, ...)
VALUES (:tripId, :rideRequestId, ..., 'MATCHED', ...)
ON CONFLICT (id) DO NOTHING;
```
`ON CONFLICT DO NOTHING` plus `uq_trip_ride_request` makes duplicate delivery a no-op. If a row is inserted, write history and outbox `trip.status.changed` with `previousStatus: null`, `status: "MATCHED"`.

**`ride.cancelled`** → if a trip exists for that `rideRequestId` and is `MATCHED`, transition to `CANCELLED_BY_RIDER` with no fee. This is the compensating path for package B's cancel/match race. If the trip has already progressed past `MATCHED`, ignore and log WARN.

**`payment.settled`** → the saga's second step:
- `status="SUCCEEDED"` and trip is `COMPLETED` or `PAYMENT_FAILED` → `PAID`, `fare = amount`, `payment_id`, outbox `trip.status.changed`.
- `status="FAILED"` and trip is `COMPLETED` → `PAYMENT_FAILED`, `fare = amount`, outbox.
- `status="REFUNDED"` → record `payment_id` and log; do **not** change the trip status. A refund is a money event, not a trip event.
- Any other current status → ignore, log WARN.

### 3.10 The saga, end to end

```
Trip: COMPLETED ──(trip.status.changed)──► Payment charges
                 ◄──(payment.settled SUCCEEDED)── Trip: PAID
                 ◄──(payment.settled FAILED)───── Trip: PAYMENT_FAILED
                                                       │
                                          admin/retry  ▼
                                                 Payment retries ──► PAID
```

**Compensation:** if Payment ends `FAILED` after `MAX_PAYMENT_ATTEMPTS`, the trip parks in `PAYMENT_FAILED`. This is a **real** business state (an unpaid ride that happened), not an error — do not roll the trip back to `ONGOING` and do not un-complete it. The compensating action is a retry or an admin write-off, both of which are endpoints, not automatic rollbacks. Say this explicitly in your report: choosing *forward* recovery over rollback for a non-reversible physical event is the correct saga design and it is worth marks.

---

## 4. Payment Service — port 8087, database `pathayam_payment`

### 4.1 Responsibilities

Compute the binding fare, simulate a payment provider, guarantee no double charge, handle retries and refunds, keep an immutable ledger.

### 4.2 Schema (`V1__payment_init.sql`)

```sql
CREATE TABLE fare_rules (
    id                 SMALLINT PRIMARY KEY,
    vehicle_type       VARCHAR(20)  NOT NULL,
    base_fare          NUMERIC(12,2) NOT NULL,
    per_km             NUMERIC(12,2) NOT NULL,
    per_minute         NUMERIC(12,2) NOT NULL,
    minimum_fare       NUMERIC(12,2) NOT NULL,
    cancellation_fee   NUMERIC(12,2) NOT NULL,
    effective_from     DATE NOT NULL,
    CONSTRAINT uq_fare_rule UNIQUE (vehicle_type, effective_from)
);
INSERT INTO fare_rules VALUES
 (1,'BIKE',   30.00,12.00,1.00, 50.00,20.00,'2026-01-01'),
 (2,'CNG',    40.00,16.00,1.50, 60.00,25.00,'2026-01-01'),
 (3,'CAR',    50.00,22.00,2.00, 80.00,30.00,'2026-01-01'),
 (4,'PREMIUM',90.00,35.00,3.00,150.00,50.00,'2026-01-01');

CREATE TABLE payments (
    id               UUID PRIMARY KEY,
    trip_id          UUID         NOT NULL,
    rider_id         UUID         NOT NULL,
    driver_id        UUID         NOT NULL,
    kind             VARCHAR(20)  NOT NULL,   -- TRIP_FARE | CANCELLATION_FEE
    amount           NUMERIC(12,2) NOT NULL,
    currency         CHAR(3)      NOT NULL DEFAULT 'BDT',
    status           VARCHAR(12)  NOT NULL,   -- PENDING|SUCCEEDED|FAILED|REFUNDED
    method           VARCHAR(20)  NOT NULL DEFAULT 'MOCK_CARD',
    distance_km      NUMERIC(9,3),
    duration_seconds INT,
    surge_multiplier NUMERIC(4,2) NOT NULL DEFAULT 1.00,
    attempts         INT          NOT NULL DEFAULT 0,
    failure_reason   VARCHAR(200),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    settled_at       TIMESTAMPTZ,
    version          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_pay_status CHECK (status IN ('PENDING','SUCCEEDED','FAILED','REFUNDED')),
    CONSTRAINT ck_pay_kind   CHECK (kind IN ('TRIP_FARE','CANCELLATION_FEE')),
    CONSTRAINT ck_pay_amount CHECK (amount >= 0),
    CONSTRAINT ck_pay_surge  CHECK (surge_multiplier BETWEEN 1.00 AND 3.00)
);
-- At most ONE payment of each kind per trip. This is the no-double-charge invariant.
CREATE UNIQUE INDEX uq_payment_per_trip_kind ON payments(trip_id, kind);
CREATE INDEX ix_pay_rider ON payments(rider_id, created_at DESC);

CREATE TABLE payment_attempts (
    id            BIGSERIAL PRIMARY KEY,
    payment_id    UUID        NOT NULL REFERENCES payments(id) ON DELETE CASCADE,
    attempt_no    INT         NOT NULL,
    outcome       VARCHAR(12) NOT NULL,     -- SUCCEEDED | FAILED
    provider_ref  VARCHAR(64),
    detail        VARCHAR(255),
    attempted_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_attempt UNIQUE (payment_id, attempt_no)
);

CREATE TABLE refunds (
    id           UUID PRIMARY KEY,
    payment_id   UUID         NOT NULL REFERENCES payments(id),
    amount       NUMERIC(12,2) NOT NULL,
    reason       VARCHAR(200) NOT NULL,
    status       VARCHAR(12)  NOT NULL,     -- PENDING | COMPLETED | FAILED
    requested_by UUID         NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    CONSTRAINT ck_refund_amount CHECK (amount > 0),
    CONSTRAINT ck_refund_status CHECK (status IN ('PENDING','COMPLETED','FAILED'))
);
CREATE INDEX ix_refunds_payment ON refunds(payment_id);

CREATE TABLE idempotency_keys (
    key          VARCHAR(80) PRIMARY KEY,
    response_body JSONB      NOT NULL,
    status_code  INT         NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE ledger_entries (
    id           BIGSERIAL PRIMARY KEY,
    payment_id   UUID         NOT NULL,
    trip_id      UUID         NOT NULL,
    entry_type   VARCHAR(20)  NOT NULL,     -- CHARGE|REFUND|FEE|DRIVER_CREDIT|PLATFORM_FEE
    account      VARCHAR(40)  NOT NULL,     -- rider:<uuid> | driver:<uuid> | platform
    amount       NUMERIC(12,2) NOT NULL,    -- signed
    currency     CHAR(3)      NOT NULL DEFAULT 'BDT',
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_ledger_trip ON ledger_entries(trip_id);
```

`uq_payment_per_trip_kind` is the whole no-double-charge story in one line. A duplicate `trip.status.changed COMPLETED` cannot create a second `TRIP_FARE` payment even if every other guard is broken.

The ledger is **append-only**. No `UPDATE`, no `DELETE` — a refund is a new negative row, never a mutation of the original. If you ever find yourself writing `UPDATE ledger_entries`, the design is wrong.

### 4.3 Fare engine

```java
public Money calculate(String vehicleType, BigDecimal distanceKm, int durationSeconds,
                       BigDecimal surge) {
    FareRule r = rules.forVehicle(vehicleType);           // defaults to CAR when unknown
    long minutes = (durationSeconds + 59) / 60;           // ceil
    BigDecimal subtotal = r.baseFare()
        .add(r.perKm().multiply(distanceKm))
        .add(r.perMinute().multiply(BigDecimal.valueOf(minutes)));
    BigDecimal total = subtotal.multiply(surge).setScale(2, RoundingMode.HALF_UP);
    return Money.bdt(total.max(r.minimumFare()));
}
```

Non-negotiable details:
- **Round exactly once**, at the end. Rounding each term separately produces different totals depending on evaluation order, and an auditor will find it.
- `setScale(2, HALF_UP)` before the `max` comparison, so the minimum-fare comparison is between two 2-scale values.
- `BigDecimal.equals` compares scale as well as value: `new BigDecimal("80.0").equals(new BigDecimal("80.00"))` is **false**. Use `compareTo() == 0` in every assertion and comparison. This trips people up in tests constantly.
- Unknown `vehicleType` → fall back to `CAR` rules and log WARN. Never throw; a fare must always be computable or the ride can never be closed out.

Surge: read from configuration `pathayam.payment.surge-multiplier` (default `1.0`), clamped to `[1.0, 3.0]`. A configurable knob is enough for the demo; do not build a demand-modelling engine.

### 4.4 Mock payment provider

```java
public interface PaymentProvider { ProviderResult charge(UUID paymentId, Money amount); }
```

`MockPaymentProvider`:
- **Deterministic**, seeded by the payment id — never `Math.random()`. A flaky test suite is worse than no test suite.
- Rule: `paymentId.hashCode()` mod 100 `< failureRatePercent` → `FAILED`, else `SUCCEEDED`. `pathayam.payment.mock.failure-rate-percent` defaults to `0` in tests and `10` in the demo profile.
- Simulated latency `pathayam.payment.mock.latency-ms` (default 50).
- Returns a fabricated `providerRef` like `MOCK-<8 hex>`.

Put the interface behind a Spring bean so the demo can flip the failure rate without a rebuild.

### 4.5 Consumer: `trip.status.changed`

```
status == 'COMPLETED':
  1. Idempotency: INSERT processed_event(eventId) — conflict → ack, return.
  2. INSERT payments(kind='TRIP_FARE', status='PENDING', amount=calculate(...))
     ON CONFLICT (trip_id, kind) DO NOTHING.
     0 rows inserted → this trip is already charged. Ack, return. No second charge.
  3. attempts += 1; call the provider.
  4. SUCCEEDED → status='SUCCEEDED', settled_at=now();
     write ledger rows:
        rider:<id>    −amount        CHARGE
        driver:<id>   +round(amount×0.80,2)  DRIVER_CREDIT
        platform      +(amount − driverCredit) PLATFORM_FEE
     (the three rows must sum to exactly 0 — assert it in a test)
     outbox → payment.settled SUCCEEDED
  5. FAILED → status='FAILED', failure_reason; outbox → payment.settled FAILED.
  6. Write a payment_attempts row either way.

status LIKE 'CANCELLED_%' AND payload.cancellationFee != null:
  Same flow with kind='CANCELLATION_FEE' and amount = cancellationFee.

any other status: ack, do nothing.
```

Note step 2 uses the **database** to decide whether a charge already exists, not a `SELECT` first. Under a duplicate delivery two threads can both pass a `SELECT`-based check; neither can win the `INSERT`.

Money must never be computed inside a retryable block that could partially apply. Everything from step 2 to step 6 is one `@Transactional` unit; the provider call is the only external effect and it is idempotent by `paymentId`.

### 4.6 Endpoints

Base `/payments`.

| Method | Path | Role | Behaviour |
|---|---|---|---|
| `POST` | `/payments/quote` | any authenticated | Stateless fare quote. Body `{"vehicleType":"CAR","distanceKm":6.482,"durationSeconds":960}` → `{"amount":"224.60","currency":"BDT","breakdown":{"base":"50.00","distance":"142.60","time":"32.00","surge":1.0,"minimumApplied":false}}`. Writes nothing. |
| `GET` | `/payments/{id}` | the rider of that payment, or `ADMIN` | Detail. `404` if not the owner. |
| `GET` | `/payments/trip/{tripId}` | participant or `ADMIN` | All payments for a trip. |
| `GET` | `/payments/mine` | `RIDER` | Paginated own payments. |
| `POST` | `/payments/{id}/retry` | `ADMIN` | Only from `FAILED`, only while `attempts < 3` → else `409`. Re-runs the provider. |
| `POST` | `/payments/{id}/refund` | `ADMIN` | §4.7. Requires header `Idempotency-Key`. |
| `GET` | `/payments/{id}/ledger` | `ADMIN` | Ledger rows for that payment. |

### 4.7 Refunds — and what a refund actually is here

The original proposal said "handle refund requests for cancelled trips". In this flow that is **unimplementable**: payment only happens at completion, so a cancelled trip has nothing to refund. What a cancelled trip may have is a **cancellation fee that was charged and later waived**. Implement the real cases and say so in your report:

1. **Double charge** — should be impossible thanks to `uq_payment_per_trip_kind`, but the endpoint exists as a manual remedy.
2. **Waived cancellation fee** — refunds a `CANCELLATION_FEE` payment.
3. **Disputed/void trip** — an admin voids a completed trip's charge.

```json
POST /payments/{id}/refund
Idempotency-Key: 6f9d2e10-1c33-4b6a-9a71-0e2f8b3c5d47
{ "amount": "244.60", "reason": "Trip disputed by rider — GPS route incorrect" }
```

Rules:
- Payment must be `SUCCEEDED` → else `409`.
- `0 < amount ≤ (payment.amount − already refunded)` → else `400`. **Compute "already refunded" as a `SUM` over `refunds` where `status='COMPLETED'`**, in the same transaction with the payment row locked `FOR UPDATE`. Without the lock, two concurrent partial refunds each pass the check and together exceed the original charge.
- `reason` 10..200 chars, required. A refund with no stated reason is unauditable.
- Full refund → payment `status='REFUNDED'`. Partial refund → payment stays `SUCCEEDED`.
- Ledger: three **new** rows mirroring the charge with opposite signs. Never edit the originals.
- Outbox → `payment.settled` with `status:"REFUNDED"` and `amount` = the **refunded** amount (package B relies on this to reverse driver earnings).

**`Idempotency-Key` handling** (required on refund):
```
1. Look up idempotency_keys by the header value.
   Found → replay the stored status_code and response_body verbatim. Do nothing else.
2. Not found → process, then INSERT the key with the response.
   A unique-key violation here means a concurrent duplicate: re-read and replay.
3. Missing header → 400.
```
Without this, a client retry after a network timeout refunds twice. This is the single most common real-world payments bug and it will be asked about.

`payment.settled` payload (frozen):
```json
{ "paymentId":"uuid","tripId":"uuid","riderId":"uuid","driverId":"uuid",
  "amount":"244.60","currency":"BDT","status":"SUCCEEDED",
  "method":"MOCK_CARD","settledAt":"…Z" }
```

---

## 5. Edge cases — every one needs a test

### Matching Service

| # | Case | Required behaviour |
|---|---|---|
| C1 | Two dispatcher threads pick the same driver for two requests | Exactly one reservation succeeds (row count 1 vs 0); the loser moves to the next candidate |
| C2 | Reservation `UPDATE` matched 0 rows | No exception, no retry of that driver, next candidate tried |
| C3 | No candidates within 3 km | `attempts += 1`, `next_attempt_at = +5s`, radius widens to 5 km on the next attempt |
| C4 | Three attempts exhausted | `NO_DRIVER_FOUND` published exactly once with `attempts: 3` |
| C5 | Driver never responds to an offer | Offer `EXPIRED` after 15 s, reservation released, next attempt scheduled |
| C6 | Service restarted with a live offer pending | Sweeper expires it after restart — proves no in-memory timers |
| C7 | Driver accepts 1 ms after `expires_at` | `409`, offer `EXPIRED`, no `ride.matched` |
| C8 | Driver accepts an offer belonging to a different driver | `404` |
| C9 | Driver accepts twice | First `200`, second `409`, exactly one `ride.matched` |
| C10 | Rider cancels between offer and accept | Accept returns `409`; no `ride.matched` |
| C11 | `driver.availability.changed` arrives out of order (old `OFFLINE` after new `AVAILABLE`) | Discarded by the `availability_at` guard |
| C12 | `AVAILABLE` event arrives while the local row is `RESERVED` | `RESERVED` preserved until `reserved_until` passes |
| C13 | Driver location 3 minutes stale | Excluded from candidates |
| C14 | Same `ride.requested` `eventId` twice | One `match_requests` row |
| C15 | Pickup at latitude 89.9 | No `NaN`/`Infinity`; `lonDelta` clamped to 180 |
| C16 | Two candidates with identical score and distance | Deterministic order by `driver_id` |
| C17 | Driver has null `rating` and null `acceptanceRate` | Scored with the 4.5 / 1.0 defaults, not `NaN` |
| C18 | Crash between reserving and inserting the offer | Reservation sweeper frees the driver within 15 s |
| C19 | Same driver offered twice for the same request | Excluded by the `NOT IN (SELECT … match_offers)` clause |
| C20 | 50 concurrent requests, 10 available drivers | ≤10 matched, no driver matched twice, remaining requests end `NO_DRIVER_FOUND` |

### Trip Service

| # | Case | Required behaviour |
|---|---|---|
| C21 | `POST /start` while `MATCHED` | `409` (must go through `DRIVER_ARRIVED`) |
| C22 | `POST /complete` while `DRIVER_ARRIVED` | `409` |
| C23 | Driver cancels while `ONGOING` | `409` — forbidden transition |
| C24 | Rider cancels while `MATCHED` | `200`, `cancellationFee` **null** |
| C25 | Rider cancels while `DRIVER_ARRIVED` | `200`, `cancellationFee` `"30.00"` |
| C26 | Rider cancels while `ONGOING` | `200`, fee charged |
| C27 | Any action on a terminal trip | `409` |
| C28 | Non-participant calls `GET /trips/{id}` | `404`, not `403` |
| C29 | Duplicate `ride.matched` | One trip row (`ON CONFLICT DO NOTHING`) |
| C30 | Two different `ride.matched` with the same `rideRequestId`, different `tripId` | Second rejected by `uq_trip_ride_request` |
| C31 | `ride.matched` for a driver with an active trip | Rejected by `uq_driver_active_trip`; ERROR logged; **no second trip** |
| C32 | Complete with zero route points | `distance_km` falls back to `estimated_distance_km` |
| C33 | Route point older than the last stored point | Discarded, distance unchanged |
| C34 | Route segment implying 500 km/h | Point stored, distance **not** incremented |
| C35 | 150 route points in one call | `400` |
| C36 | Route points while `MATCHED` | `409` |
| C37 | Rate a trip that is `ONGOING` | `409` |
| C38 | Rate twice in the same direction | `409` (`uq_rating_once`) |
| C39 | Rate in both directions | Both succeed; two `trip.rated` events |
| C40 | `score = 0` or `6` | `400` |
| C41 | Rater is not a participant | `404` |
| C42 | `payment.settled SUCCEEDED` for a trip already `PAID` | Ignored, no duplicate event |
| C43 | `payment.settled FAILED` then `SUCCEEDED` on retry | `PAYMENT_FAILED` → `PAID` |
| C44 | `payment.settled REFUNDED` | Trip status unchanged; refund recorded |
| C45 | `duration_seconds` when `started_at` is null (bad data) | `0`, never negative |
| C46 | Trip completed at exactly `started_at` | `duration_seconds = 0`; fare falls back to `MINIMUM_FARE` |

### Payment Service

| # | Case | Required behaviour |
|---|---|---|
| C47 | Duplicate `trip.status.changed COMPLETED` | Exactly one `TRIP_FARE` payment; rider charged once |
| C48 | Fare for 6.482 km, 960 s, `CAR` | `50 + 142.604 + 2×16 = 224.604` → `"224.60"`. Assert the exact string |
| C49 | Fare for 0.1 km, 30 s | `MINIMUM_FARE` `"80.00"` |
| C50 | 961 seconds | `durationMinutes = 17` (ceil), not 16 |
| C51 | Surge 1.5 | Applied to the subtotal, rounded once at the end |
| C52 | Surge 5.0 in config | Clamped to 3.0 |
| C53 | `BigDecimal` scale assertion | Every stored and emitted amount has `scale() == 2`; comparisons use `compareTo`, never `equals` |
| C54 | Unknown `vehicleType` | Falls back to `CAR`, WARN logged, no exception |
| C55 | Provider fails | Payment `FAILED`, `payment.settled FAILED` published, `payment_attempts` row written |
| C56 | Retry a `FAILED` payment | `SUCCEEDED`, second `payment.settled` published |
| C57 | Retry a `SUCCEEDED` payment | `409` |
| C58 | 4th retry | `409` (`attempts < 3`) |
| C59 | Refund without `Idempotency-Key` | `400` |
| C60 | Same `Idempotency-Key` twice | Second call replays the first response byte-for-byte; **one** `refunds` row |
| C61 | Two concurrent partial refunds of 60% each | Exactly one succeeds; the other `400` "exceeds refundable amount" |
| C62 | Refund exceeding the payment amount | `400` |
| C63 | Refund of a `FAILED` payment | `409` |
| C64 | Refund with a 5-character reason | `400` |
| C65 | Ledger balance after a charge | The three rows sum to exactly `0.00` |
| C66 | Ledger after a full refund | All six rows sum to exactly `0.00` |
| C67 | Cancellation fee event | `CANCELLATION_FEE` payment of `"30.00"`; a `TRIP_FARE` for the same trip is still possible (different `kind`) |
| C68 | `trip.status.changed CANCELLED_*` with `cancellationFee: null` | No payment created |
| C69 | Quote endpoint | Writes nothing — assert the `payments` table row count is unchanged |
| C70 | `GET /payments/{id}` for another rider's payment | `404` |

---

## 6. Test plan

Tooling: JUnit 5, AssertJ, Mockito, Testcontainers (`postgresql`, `rabbitmq`), `spring-rabbit-test`, `awaitility`, `jacoco`.

### 6.1 Unit tests (no Spring context)

| Class | Tests |
|---|---|
| `TripStateMachine` | Every cell of the transition matrix — legal and illegal, all 9 statuses |
| `CancellationFeePolicy` | C24, C25, C26; never charged for driver/system cancellation |
| `FareCalculator` | C48–C54; scale is 2; `compareTo` used throughout; ceil on minutes |
| `CandidateScorer` | Weights sum to 1.0; nulls defaulted; deterministic tie-break (C16, C17) |
| `GeoUtils` | Known pair to 3 dp; pole clamping (C15) |
| `RoutePointAccumulator` | C33, C34 — out-of-order discarded, implausible segment skipped |
| `MockPaymentProvider` | Deterministic for a fixed id; failure rate 0 always succeeds; 100 always fails |
| `LedgerBalancer` | Charge rows sum to 0; refund rows sum to 0 (C65, C66) |

### 6.2 Slice tests

- `@WebMvcTest` per controller: status codes and the exact error envelope for every documented failure; participation checks return `404` not `403`.
- `@DataJpaTest` + Testcontainers Postgres: `uq_one_live_offer_per_driver`, `uq_trip_ride_request`, `uq_driver_active_trip`, `uq_payment_per_trip_kind`, `uq_rating_once`, and the conditional reservation `UPDATE` row counts.

### 6.3 Integration tests (Testcontainers Postgres + RabbitMQ)

| Test | Assertion |
|---|---|
| `DoubleAssignmentIT` | Seed 1 available driver + 2 requests; run 2 dispatcher threads → exactly 1 offer, exactly 1 `RESERVED` |
| `HighConcurrencyMatchIT` | 50 requests, 10 drivers → ≤10 matched, no driver twice, rest `NO_DRIVER_FOUND` (C20) |
| `OfferExpiryIT` | Offer, wait 16 s (`awaitility`) → `EXPIRED`, driver `AVAILABLE`, retry scheduled |
| `RestartSafeExpiryIT` | Insert an expired `OFFERED` row directly, start the app → swept within 2 s (C6) |
| `AcceptRaceIT` | Two concurrent accepts of one offer → 1× `200`, 1× `409`, exactly 1 `ride.matched` on the topic |
| `CancelDuringOfferIT` | Publish `ride.cancelled` while an offer is live → accept `409`, no `ride.matched` |
| `TripLifecycleIT` | `ride.matched` → trip `MATCHED` → arrive → start → route points → complete → assert `trip.status.changed` payloads at each step |
| `TripDuplicateMatchIT` | Same `ride.matched` twice → one trip row |
| `PaymentSagaIT` | Publish `COMPLETED` → payment `SUCCEEDED` → `payment.settled` → trip `PAID`. Full round trip. |
| `PaymentFailureSagaIT` | Failure rate 100 → trip `PAYMENT_FAILED`; admin retry with rate 0 → `PAID` |
| `NoDoubleChargeIT` | Publish the identical `COMPLETED` envelope 5× → exactly 1 payment row, 1 charge in the ledger (C47) |
| `RefundIdempotencyIT` | Same `Idempotency-Key` twice → identical response, 1 refund row (C60) |
| `ConcurrentRefundIT` | Two threads, 60% each → 1 success, 1 `400` (C61) |
| `LedgerBalanceIT` | After charge + full refund, `SUM(amount)` over `ledger_entries` for the trip is exactly `0.00` |
| `DltIT` | Malformed JSON delivered to a queue → routed to the corresponding DLQ (e.g. `pathayam.matching.ride.requested.dlq`); the next valid message still processed |

### 6.4 Smoke script

`scripts/smoke-c.sh` — drive the saga using the RabbitMQ HTTP Management API and `curl`:

```bash
# Publish a driver.availability.changed event via the RabbitMQ Management HTTP API
curl -s -u guest:guest -XPOST http://localhost:15672/api/exchanges/%2F/pathayam.events/publish \
  -H 'Content-Type: application/json' \
  -d '{
    "routing_key": "pathayam.driver.availability.changed",
    "payload": "{\"eventId\":\"00000000-0000-0000-0000-000000000001\",\"eventType\":\"driver.availability.changed\",\"occurredAt\":\"2026-08-14T10:00:00.000Z\",\"version\":1,\"correlationId\":\"00000000-0000-0000-0000-000000000002\",\"payload\":{\"driverId\":\"11111111-1111-4111-8111-111111111111\",\"status\":\"AVAILABLE\",\"vehicleType\":\"CAR\",\"rating\":4.72,\"acceptanceRate\":0.88,\"changedAt\":\"2026-08-14T10:00:00.000Z\"}}",
    "payload_encoding": "string",
    "properties": {"content_type": "application/json", "delivery_mode": 2}
  }'
```
```bash
curl -s localhost:8085/matching/drivers/available -H 'X-User-Id: 99999999-9999-4999-8999-999999999999' -H 'X-User-Roles: ADMIN'
```
```bash
curl -s -XPOST localhost:8087/payments/quote -H 'Content-Type: application/json' -H 'X-User-Id: 11111111-1111-4111-8111-111111111111' -H 'X-User-Roles: RIDER' -d '{"vehicleType":"CAR","distanceKm":6.482,"durationSeconds":960}'
```

---

## 7. Deliverables checklist

- [ ] `services/matching-service` — CQRS projection with out-of-order guards, dispatcher, offer/expiry/reservation sweepers, conditional-update reservation, scoring, endpoints in §2.7
- [ ] `services/trip-service` — full state machine with guards, route accumulation with staleness and speed sanity checks, ratings, endpoints in §3.4, saga consumers
- [ ] `services/payment-service` — fare engine, mock provider, idempotent charging, retries, refunds with `Idempotency-Key`, append-only ledger, endpoints in §4.6
- [ ] All three run with `pathayam.security.mode=dev` and nothing else running
- [ ] All produced events match the frozen envelope byte-for-byte (assert on serialised JSON, not the DTO)
- [ ] Every consumer is idempotent, proven by a replay test
- [ ] `Dockerfile` per service (multi-stage `maven:3.9-eclipse-temurin-21` → `eclipse-temurin:21-jre-alpine`)
- [ ] Every edge case C1–C70 has a test
- [ ] `mvn clean verify` green from a clean clone; JaCoCo ≥ 70% on service/domain classes
- [ ] `git log --format='%an <%ae>%n%b' | grep -iE 'claude|anthropic|co-authored|generated with'` prints nothing
