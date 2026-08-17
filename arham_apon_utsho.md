# Package B — People & Live Tracking

**Owner:** Arham Apon Utsho (220042153)
**Project:** Pathayam — microservice ride-sharing platform
**Services you own:** Rider Service (8083), Driver Service (8084, includes WebSocket live tracking)
**Databases you own:** `pathayam_rider`, `pathayam_driver`

> This file is self-contained. Every schema, endpoint, event payload, formula, edge case, and test case you need is below. You never need to run another package's service — not to build, not to test.

---

## 0. Ground rules

1. **Java 21, Spring Boot 3.3.4, Spring Cloud 2023.0.3, Maven.** Do not change these versions.
2. Two Maven modules under `services/`: `rider-service`, `driver-service`. Each has its own `pom.xml`, `Dockerfile`, and Flyway migrations. No shared code module between them — a shared jar would couple them and defeat the point.
3. **All money is `BigDecimal` / `NUMERIC(12,2)`, currency `BDT`, scale exactly 2, `RoundingMode.HALF_UP`, serialised in JSON as a string** (`"222.60"`, never `222.6`). Using `double` for money is an automatic defect.
4. **All timestamps are `TIMESTAMPTZ` in UTC**, serialised ISO-8601 with `Z` and milliseconds.
5. **All IDs are UUID v4**, lowercase canonical strings.
6. Packages: `com.pathayam.rider`, `com.pathayam.driver`.
7. `spring.jpa.hibernate.ddl-auto=validate` and Flyway owns the schema. Never `update`.
8. `spring.jpa.open-in-view=false`.
9. **Git:** `git config user.name "Arham Apon Utsho"` + your student email. No `Co-Authored-By` trailer, no AI/assistant name, no "Generated with", no robot emoji anywhere in history. Do not commit `.claude/`, `CLAUDE.md`, or chat transcripts. Conventional Commits. Branches: `aau/<service>/<topic>`.

---

## 1. Frozen contract slices you must implement exactly

### 1.1 Security mode

Both services read:

```yaml
pathayam:
  security:
    mode: ${PATHAYAM_SECURITY_MODE:jwks}    # jwks | dev
    jwks-uri: ${JWKS_URI:http://localhost:8081/auth/.well-known/jwks.json}
```

- `jwks` — validate `Authorization: Bearer <jwt>` against the JWKS URI (`spring-boot-starter-oauth2-resource-server`). Identity = JWT `sub`; roles = the `roles` claim.
- `dev` — **skip JWT validation**; take identity from the `X-User-Id` header and roles from `X-User-Roles` (comma-separated). Return `401 UNAUTHENTICATED` if `X-User-Id` is missing or is not a valid UUID.

**Build and test everything in `dev` mode.** This is precisely what removes your dependency on Asig's Identity Service. Log `WARN` on startup when `dev` is active.

**Security rule that must never be broken:** the caller's identity comes *only* from `X-User-Id` (dev) or the JWT `sub` (jwks). Never accept a `riderId` or `driverId` from a request body or query parameter on a non-admin route. If a body contains one, ignore it. A test must prove that supplying someone else's id in the body does not change whose data is affected.

### 1.2 Error envelope

Every non-2xx body, from one `@RestControllerAdvice` per service:

```json
{
  "timestamp": "2026-08-14T10:15:30.123Z",
  "status": 409,
  "error": "CONFLICT",
  "message": "Driver cannot go offline while on an active trip",
  "path": "/drivers/me/status",
  "correlationId": "0f1a2b3c-4d5e-6f70-8192-a3b4c5d6e7f8"
}
```

Codes: `VALIDATION_ERROR` 400, `UNAUTHENTICATED` 401, `FORBIDDEN` 403, `NOT_FOUND` 404, `CONFLICT` 409, `RATE_LIMITED` 429, `UPSTREAM_UNAVAILABLE` 503, `INTERNAL_ERROR` 500. Never leak a stack trace or SQL text.

### 1.3 Haversine distance — frozen

```java
private static final double EARTH_RADIUS_KM = 6371.0088;

public static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
    double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
    double dp = Math.toRadians(lat2 - lat1), dl = Math.toRadians(lon2 - lon1);
    double a = Math.sin(dp / 2) * Math.sin(dp / 2)
             + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
    return 2 * EARTH_RADIUS_KM * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}
```
Round to **3 decimal places** everywhere it appears in an API response or event payload.

### 1.4 Fare estimate — frozen constants

```
BASE_FARE     = 50.00      PER_KM   = 22.00      PER_MINUTE = 2.00
MINIMUM_FARE  = 80.00      DEFAULT_SURGE = 1.0

subtotal = BASE_FARE + (PER_KM × distanceKm) + (PER_MINUTE × durationMinutes)
total    = max(MINIMUM_FARE, round(subtotal × surge, 2))       // HALF_UP, once, at the end
```

For the pre-request estimate, `durationMinutes = ceil(distanceKm / 25.0 × 60)` — a fixed 25 km/h city-average assumption. Document in code that this is **advisory only**; Payment Service (package C) computes the binding fare at completion from actual distance and duration. The duplication is deliberate and it is what keeps you independent of package C.

### 1.5 RabbitMQ (AMQP 0-9-1)

Broker: RabbitMQ 3.13. Connection via `RABBITMQ_HOST` (default `localhost`) and `RABBITMQ_PORT` (default `5672`).

Exchange: `pathayam.events` (durable, topic type). Declare it and your queues on startup via Spring AMQP `@Configuration` beans.

**Message envelope on every routing key (in and out) is identical to the frozen contract.**

**You produce** (publish to `pathayam.events` with these routing keys):

| Routing Key | From |
|---|---|
| `pathayam.ride.requested` | Rider |
| `pathayam.ride.cancelled` | Rider |
| `pathayam.driver.availability.changed` | Driver |
| `pathayam.driver.location.updated` | Driver |

**You consume** (bind durable queues to `pathayam.events`):

| Routing Key | Queue | Consumed by | Purpose |
|---|---|---|---|
| `pathayam.ride.matched` | `pathayam.rider.ride.matched` / `pathayam.driver.ride.matched` | Rider, Driver | mark request `MATCHED`; mark driver `BUSY`; create trip-history row |
| `pathayam.ride.no_driver_found` | `pathayam.rider.ride.no_driver_found` | Rider | mark request `NO_DRIVER_FOUND` |
| `pathayam.trip.status.changed` | `pathayam.rider.trip.status.changed` / `pathayam.driver.trip.status.changed` | Rider, Driver | update the trip-history read model; free the driver on terminal states |
| `pathayam.trip.rated` | `pathayam.rider.trip.rated` / `pathayam.driver.trip.rated` | Rider, Driver | update rating aggregates |
| `pathayam.payment.settled` | `pathayam.rider.payment.settled` / `pathayam.driver.payment.settled` | Rider, Driver | update fare/earnings on the history rows |

Payload schemas for everything you consume (reproduce these DTOs exactly):

```json
// ride.matched
{ "rideRequestId":"uuid","riderId":"uuid","driverId":"uuid","tripId":"uuid",
  "vehicleType":"CAR","matchedAt":"…Z",
  "pickupLatitude":23.780636,"pickupLongitude":90.419325,
  "dropoffLatitude":23.750890,"dropoffLongitude":90.393500,
  "estimatedDistanceKm":6.482,"estimatedFare":"222.60" }

// ride.no_driver_found
{ "rideRequestId":"uuid","riderId":"uuid","attempts":3,"decidedAt":"…Z" }

// trip.status.changed
{ "tripId":"uuid","rideRequestId":"uuid","riderId":"uuid","driverId":"uuid",
  "previousStatus":"ONGOING","status":"COMPLETED","distanceKm":6.912,"durationSeconds":1140,
  "fare":"244.60","cancellationFee":null,"changedAt":"…Z" }

// trip.rated
{ "tripId":"uuid","raterId":"uuid","rateeId":"uuid",
  "direction":"RIDER_TO_DRIVER","score":5,"comment":"Smooth ride","ratedAt":"…Z" }

// payment.settled
{ "paymentId":"uuid","tripId":"uuid","riderId":"uuid","driverId":"uuid",
  "amount":"244.60","currency":"BDT","status":"SUCCEEDED","method":"MOCK_CARD","settledAt":"…Z" }
```

**Idempotency is mandatory on every consumer.** In the same transaction as your state change, `INSERT INTO processed_event(event_id) VALUES (?)`. A duplicate-key violation means you have already handled this event — roll back nothing, just ack the AMQP message and return. RabbitMQ delivers at-least-once; without this your rating averages drift and drivers get freed twice.

Spring AMQP configuration (both services):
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

Dead-letter handling: each queue is declared with `x-dead-letter-exchange=pathayam.events.dlx`. After 3 failed attempts (exponential backoff 1 s, 2 s, 4 s), the listener rejects the message (`basicNack`, `requeue=false`) and it routes to the DLQ (`pathayam.<service>.<event>.dlq`). Add `JsonParseException` and `IllegalArgumentException` as non-retryable exceptions — a malformed message is malformed forever and must not occupy retry slots.

---

## 2. Rider Service — port 8083, database `pathayam_rider`

### 2.1 Responsibilities

Rider profile, saved locations, ride-request lifecycle **up to the moment of matching**, fare estimation, and a RabbitMQ-fed read model of the rider's trip history built from AMQP queue consumers.

**Ownership boundary you must respect (this fixes a real defect in the original proposal):** `RideRequest` owns the *pre-match* phase only. `Trip` (package C) owns everything from `MATCHED` onward. Your `RideRequest` never has a state called `ONGOING` or `COMPLETED`, and you never write trip state — you only mirror it into a read model for the history screen.

### 2.2 Schema (`V1__rider_init.sql`)

```sql
CREATE TABLE riders (
    id                UUID PRIMARY KEY,             -- equals the Identity user id
    full_name         VARCHAR(120) NOT NULL,
    phone             VARCHAR(20)  NOT NULL,
    email             VARCHAR(254) NOT NULL,
    home_address      VARCHAR(255),
    rating_sum        INT          NOT NULL DEFAULT 0,
    rating_count      INT          NOT NULL DEFAULT 0,
    total_trips       INT          NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version           BIGINT       NOT NULL DEFAULT 0
);

CREATE TABLE saved_locations (
    id           UUID PRIMARY KEY,
    rider_id     UUID         NOT NULL REFERENCES riders(id) ON DELETE CASCADE,
    label        VARCHAR(40)  NOT NULL,             -- HOME | WORK | free text
    address      VARCHAR(255) NOT NULL,
    latitude     DOUBLE PRECISION NOT NULL,
    longitude    DOUBLE PRECISION NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_saved_loc_label UNIQUE (rider_id, label),
    CONSTRAINT ck_saved_lat CHECK (latitude  BETWEEN -90  AND 90),
    CONSTRAINT ck_saved_lon CHECK (longitude BETWEEN -180 AND 180)
);

CREATE TABLE ride_requests (
    id                     UUID PRIMARY KEY,
    rider_id               UUID         NOT NULL REFERENCES riders(id),
    status                 VARCHAR(20)  NOT NULL,   -- PENDING|MATCHED|NO_DRIVER_FOUND|CANCELLED
    pickup_latitude        DOUBLE PRECISION NOT NULL,
    pickup_longitude       DOUBLE PRECISION NOT NULL,
    pickup_address         VARCHAR(255) NOT NULL,
    dropoff_latitude       DOUBLE PRECISION NOT NULL,
    dropoff_longitude      DOUBLE PRECISION NOT NULL,
    dropoff_address        VARCHAR(255) NOT NULL,
    vehicle_type           VARCHAR(20)  NOT NULL,   -- BIKE|CNG|CAR|PREMIUM
    estimated_distance_km  NUMERIC(9,3) NOT NULL,
    estimated_fare         NUMERIC(12,2) NOT NULL,
    matched_trip_id        UUID,
    matched_driver_id      UUID,
    cancel_reason          VARCHAR(40),
    requested_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    resolved_at            TIMESTAMPTZ,
    version                BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_rr_status  CHECK (status IN ('PENDING','MATCHED','NO_DRIVER_FOUND','CANCELLED')),
    CONSTRAINT ck_rr_vehicle CHECK (vehicle_type IN ('BIKE','CNG','CAR','PREMIUM')),
    CONSTRAINT ck_rr_pickup_lat  CHECK (pickup_latitude   BETWEEN -90  AND 90),
    CONSTRAINT ck_rr_pickup_lon  CHECK (pickup_longitude  BETWEEN -180 AND 180),
    CONSTRAINT ck_rr_drop_lat    CHECK (dropoff_latitude  BETWEEN -90  AND 90),
    CONSTRAINT ck_rr_drop_lon    CHECK (dropoff_longitude BETWEEN -180 AND 180)
);

-- At most one PENDING request per rider. Enforced by the database, not by a read-then-write check.
CREATE UNIQUE INDEX uq_one_pending_per_rider
    ON ride_requests(rider_id) WHERE status = 'PENDING';

CREATE INDEX ix_rr_rider_time ON ride_requests(rider_id, requested_at DESC);

-- Read model, fed by RabbitMQ consumers. Never written by an HTTP request.
CREATE TABLE rider_trip_history (
    trip_id          UUID PRIMARY KEY,
    ride_request_id  UUID         NOT NULL,
    rider_id         UUID         NOT NULL,
    driver_id        UUID         NOT NULL,
    status           VARCHAR(24)  NOT NULL,
    pickup_address   VARCHAR(255),
    dropoff_address  VARCHAR(255),
    distance_km      NUMERIC(9,3),
    duration_seconds INT,
    fare             NUMERIC(12,2),
    cancellation_fee NUMERIC(12,2),
    payment_status   VARCHAR(12),
    driver_rating_given SMALLINT,
    started_at       TIMESTAMPTZ,
    ended_at         TIMESTAMPTZ,
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_rth_rider_time ON rider_trip_history(rider_id, updated_at DESC);

-- Transactional outbox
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

`uq_one_pending_per_rider` is a partial unique index. It makes "a rider can only have one open request" a database invariant. A `SELECT` then `INSERT` check loses this race under concurrency; the index does not.

### 2.3 The transactional outbox

**Why:** if you save the `ride_request` row and then publish to RabbitMQ as two separate operations, a crash between them loses the event and the request sits `PENDING` forever. If you publish first and the DB save fails, Matching hunts for a request that does not exist.

**Pattern:**
1. In one `@Transactional` method: insert the `ride_requests` row **and** an `outbox` row.
2. A `@Scheduled(fixedDelay = 500)` poller reads up to 100 rows `WHERE published_at IS NULL ORDER BY created_at`, publishes each to the `pathayam.events` exchange with the appropriate routing key, and sets `published_at = now()`.
3. Use `SELECT … FOR UPDATE SKIP LOCKED` in the poller so two instances never publish the same row.

This gives at-least-once delivery, which is why every consumer needs the `processed_event` table. Do not chase exactly-once; it is not achievable here and not required.

### 2.4 Endpoints

Base path `/riders`. Role required: `RIDER` (or `ADMIN` on the admin route).

#### `POST /riders/me` — create or update own profile (upsert)

```json
{ "fullName": "Rahim Uddin", "phone": "+8801711223344", "email": "r@example.com", "homeAddress": "Gulshan 1" }
```
The rider `id` is the caller's id — never taken from the body. `200` on update, `201` on create.

#### `GET /riders/me`
```json
{ "id":"uuid","fullName":"…","phone":"…","email":"…","homeAddress":"…",
  "rating": 4.83, "ratingCount": 12, "totalTrips": 14, "createdAt":"…Z" }
```
`rating` = `ratingSum / ratingCount` rounded to 2 dp, or `null` when `ratingCount = 0`. **Do not divide by zero and do not return `0.0` for an unrated rider** — a new rider showing 0.00 stars is a real bug.

#### `POST /riders/me/locations`
```json
{ "label": "HOME", "address": "House 12, Road 5, Gulshan 1", "latitude": 23.780636, "longitude": 90.419325 }
```
`201`. `409` if the label already exists for that rider. Max **20** saved locations per rider → `409` beyond that.

#### `GET /riders/me/locations` · `DELETE /riders/me/locations/{id}`
`204` on delete. `404` if not found **or not owned by the caller** — never `403`, which would confirm the id exists.

#### `POST /riders/me/fare-estimate`

```json
{ "pickupLatitude":23.780636,"pickupLongitude":90.419325,
  "dropoffLatitude":23.750890,"dropoffLongitude":90.393500,
  "vehicleType":"CAR" }
```
Response `200`:
```json
{ "distanceKm": 6.482, "estimatedDurationMinutes": 16,
  "estimatedFare": "222.60", "currency": "BDT", "surgeMultiplier": 1.0,
  "advisory": "Final fare is calculated from the actual route at trip completion." }
```
Stateless — writes nothing.

#### `POST /riders/me/requests` — create a ride request

```json
{ "pickupLatitude":23.780636,"pickupLongitude":90.419325,"pickupAddress":"Gulshan 1",
  "dropoffLatitude":23.750890,"dropoffLongitude":90.393500,"dropoffAddress":"Dhanmondi 27",
  "vehicleType":"CAR" }
```

Validation:
- All four coordinates present and in range → else `400`.
- Addresses 3..255 chars.
- `vehicleType` ∈ `BIKE`, `CNG`, `CAR`, `PREMIUM`.
- **Pickup and dropoff more than 50 m apart** → else `400 VALIDATION_ERROR` `"Pickup and dropoff are too close"`.
- **Distance ≤ 100 km** → else `400`. An unbounded trip length lets someone request Dhaka→Chittagong and blow up your fare arithmetic.
- Rider has no `PENDING` request → else `409 CONFLICT`. Catch the unique-index violation and translate it; do not pre-check.

Response `201`:
```json
{ "rideRequestId":"uuid","status":"PENDING","estimatedDistanceKm":6.482,
  "estimatedFare":"222.60","requestedAt":"…Z" }
```

Side effect, same transaction: outbox row → `pathayam.ride.requested`, key `rideRequestId`, payload:
```json
{ "rideRequestId":"uuid","riderId":"uuid",
  "pickupLatitude":23.780636,"pickupLongitude":90.419325,"pickupAddress":"Gulshan 1",
  "dropoffLatitude":23.750890,"dropoffLongitude":90.393500,"dropoffAddress":"Dhanmondi 27",
  "estimatedDistanceKm":6.482,"estimatedFare":"222.60","requestedAt":"…Z" }
```

> The payload has no `vehicleType` field in the frozen contract. Store `vehicle_type` locally for your own filtering and reporting, but do **not** add it to the event — the contract is frozen and Matching's DTO will reject an unknown field only if configured to, which is exactly the kind of integration break week 6 does not need.

#### `GET /riders/me/requests/{id}`
```json
{ "rideRequestId":"uuid","status":"MATCHED","matchedTripId":"uuid","matchedDriverId":"uuid",
  "pickupAddress":"…","dropoffAddress":"…","estimatedFare":"222.60",
  "requestedAt":"…Z","resolvedAt":"…Z" }
```
`404` if not owned by the caller.

#### `GET /riders/me/requests` — paginated, `page`/`size` (default 0/20, max 100), optional `status`.

#### `POST /riders/me/requests/{id}/cancel`
```json
{ "reason": "RIDER_CHANGED_MIND" }
```
`reason` ∈ `RIDER_CHANGED_MIND`, `TOO_LONG_WAIT`, `WRONG_LOCATION`, `OTHER`.

- Legal only from `PENDING`. From `MATCHED` → `409 CONFLICT` with `"Ride already matched; cancel the trip instead"`. **This is important:** once matched, the trip belongs to package C and cancelling it is `POST /trips/{id}/cancel`, not this endpoint. Cancelling here would leave a live trip with no request behind it.
- Sets `status='CANCELLED'`, `cancel_reason`, `resolved_at`.
- Outbox → `pathayam.ride.cancelled`: `{ "rideRequestId":"uuid","riderId":"uuid","reason":"RIDER_CHANGED_MIND","cancelledAt":"…Z" }`
- `204`.

#### `GET /riders/me/trips` — the read model

Paginated, `status` filter optional, sorted `updated_at DESC` with `trip_id` as tie-breaker.
```json
{ "content":[{ "tripId":"uuid","status":"COMPLETED","pickupAddress":"…","dropoffAddress":"…",
   "distanceKm":6.912,"durationSeconds":1140,"fare":"244.60","paymentStatus":"SUCCEEDED",
   "driverRatingGiven":5,"startedAt":"…Z","endedAt":"…Z" }],
  "page":0,"size":20,"totalElements":14,"totalPages":1 }
```

#### `GET /riders/{riderId}` — `ADMIN` only. `403` for anyone else.

### 2.5 Consumers

| Topic | Action |
|---|---|
| `ride.matched` | If the request is `PENDING` → `status='MATCHED'`, set `matched_trip_id`, `matched_driver_id`, `resolved_at`. Insert/upsert `rider_trip_history` with `status='MATCHED'`. If the request is `CANCELLED` (the rider cancelled in the same instant the match landed) → **do not** overwrite; log at WARN and emit a compensating `ride.cancelled` so Matching/Trip can unwind. This race is real and must be handled. |
| `ride.no_driver_found` | `PENDING` → `NO_DRIVER_FOUND`, `resolved_at`. Any other state → ignore. |
| `trip.status.changed` | Upsert `rider_trip_history`: `status`, `distance_km`, `duration_seconds`, `fare`, `cancellation_fee`, `started_at` (on `ONGOING`), `ended_at` (on any terminal). On a terminal status increment `riders.total_trips` **only when the status is `COMPLETED` or `PAID`** — cancelled trips must not count. |
| `trip.rated` | `direction='DRIVER_TO_RIDER'` → add `score` to `riders.rating_sum`, increment `rating_count`. `direction='RIDER_TO_DRIVER'` → set `rider_trip_history.driver_rating_given`. |
| `payment.settled` | Set `rider_trip_history.payment_status` and `fare = amount`. |

**Out-of-order events must be expected.** AMQP delivers messages in queue order, but retries and requeues can alter arrival order, and `payment.settled` and `trip.rated` events may arrive before or after the corresponding `trip.status.changed`. Two rules:
1. Every consumer writes with an **upsert** (`ON CONFLICT … DO UPDATE`), never a blind `INSERT`.
2. Guard status regressions: never move `rider_trip_history.status` backwards. Keep an ordinal map (`MATCHED=1, DRIVER_ARRIVED=2, ONGOING=3, COMPLETED=4, PAID=5`, all `CANCELLED_*=9`) and ignore an update whose ordinal is lower than the stored one.

---

## 3. Driver Service — port 8084, database `pathayam_driver`

### 3.1 Responsibilities

Driver profile, vehicles, documents and verification, the availability state machine, live location ingest and WebSocket fan-out, an earnings/trip-history read model, and rating aggregates.

### 3.2 Schema (`V1__driver_init.sql`)

```sql
CREATE TABLE drivers (
    id                 UUID PRIMARY KEY,            -- equals the Identity user id
    full_name          VARCHAR(120) NOT NULL,
    phone              VARCHAR(20)  NOT NULL,
    email              VARCHAR(254) NOT NULL,
    license_number     VARCHAR(40)  NOT NULL,
    verification_status VARCHAR(12) NOT NULL DEFAULT 'PENDING',  -- PENDING|VERIFIED|REJECTED
    availability       VARCHAR(12)  NOT NULL DEFAULT 'OFFLINE',  -- OFFLINE|AVAILABLE|BUSY
    active_trip_id     UUID,
    rating_sum         INT          NOT NULL DEFAULT 0,
    rating_count       INT          NOT NULL DEFAULT 0,
    offers_received    INT          NOT NULL DEFAULT 0,
    offers_accepted    INT          NOT NULL DEFAULT 0,
    total_trips        INT          NOT NULL DEFAULT 0,
    lifetime_earnings  NUMERIC(14,2) NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version            BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_drivers_license CHECK (length(license_number) BETWEEN 4 AND 40),
    CONSTRAINT ck_drv_verif  CHECK (verification_status IN ('PENDING','VERIFIED','REJECTED')),
    CONSTRAINT ck_drv_avail  CHECK (availability IN ('OFFLINE','AVAILABLE','BUSY')),
    -- BUSY implies an active trip; AVAILABLE/OFFLINE implies none. Invariant in the schema.
    CONSTRAINT ck_drv_busy_trip CHECK (
        (availability = 'BUSY' AND active_trip_id IS NOT NULL)
        OR (availability <> 'BUSY' AND active_trip_id IS NULL))
);
CREATE UNIQUE INDEX uq_drivers_license_number ON drivers(upper(license_number));

CREATE TABLE vehicles (
    id             UUID PRIMARY KEY,
    driver_id      UUID        NOT NULL REFERENCES drivers(id) ON DELETE CASCADE,
    vehicle_type   VARCHAR(20) NOT NULL,            -- BIKE|CNG|CAR|PREMIUM
    make           VARCHAR(40) NOT NULL,
    model          VARCHAR(40) NOT NULL,
    year           SMALLINT    NOT NULL,
    plate_number   VARCHAR(20) NOT NULL,
    colour         VARCHAR(24),
    seats          SMALLINT    NOT NULL DEFAULT 4,
    is_primary     BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_veh_type  CHECK (vehicle_type IN ('BIKE','CNG','CAR','PREMIUM')),
    CONSTRAINT ck_veh_year  CHECK (year BETWEEN 1990 AND 2100),
    CONSTRAINT ck_veh_seats CHECK (seats BETWEEN 1 AND 8)
);
CREATE UNIQUE INDEX uq_vehicles_plate   ON vehicles(upper(replace(plate_number,' ','')));
CREATE UNIQUE INDEX uq_vehicles_primary ON vehicles(driver_id) WHERE is_primary = TRUE;

CREATE TABLE driver_documents (
    id            UUID PRIMARY KEY,
    driver_id     UUID        NOT NULL REFERENCES drivers(id) ON DELETE CASCADE,
    doc_type      VARCHAR(30) NOT NULL,             -- LICENSE|REGISTRATION|INSURANCE|NID
    reference     VARCHAR(120) NOT NULL,            -- a URL or file reference; no binaries in the DB
    status        VARCHAR(12) NOT NULL DEFAULT 'PENDING',
    expires_on    DATE,
    uploaded_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_at   TIMESTAMPTZ,
    CONSTRAINT ck_doc_type   CHECK (doc_type IN ('LICENSE','REGISTRATION','INSURANCE','NID')),
    CONSTRAINT ck_doc_status CHECK (status IN ('PENDING','APPROVED','REJECTED'))
);
CREATE UNIQUE INDEX uq_doc_type_per_driver ON driver_documents(driver_id, doc_type);

CREATE TABLE driver_locations (
    driver_id       UUID PRIMARY KEY REFERENCES drivers(id) ON DELETE CASCADE,
    latitude        DOUBLE PRECISION NOT NULL,
    longitude       DOUBLE PRECISION NOT NULL,
    heading_degrees DOUBLE PRECISION,
    speed_kph       DOUBLE PRECISION,
    recorded_at     TIMESTAMPTZ NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_loc_lat CHECK (latitude  BETWEEN -90  AND 90),
    CONSTRAINT ck_loc_lon CHECK (longitude BETWEEN -180 AND 180),
    CONSTRAINT ck_loc_hdg CHECK (heading_degrees IS NULL OR heading_degrees BETWEEN 0 AND 360),
    CONSTRAINT ck_loc_spd CHECK (speed_kph IS NULL OR speed_kph BETWEEN 0 AND 300)
);
-- Bounding-box prefilter for the "nearby drivers" query
CREATE INDEX ix_driver_locations_bbox ON driver_locations(latitude, longitude);

CREATE TABLE driver_trip_history (
    trip_id          UUID PRIMARY KEY,
    driver_id        UUID         NOT NULL,
    rider_id         UUID         NOT NULL,
    status           VARCHAR(24)  NOT NULL,
    distance_km      NUMERIC(9,3),
    duration_seconds INT,
    fare             NUMERIC(12,2),
    driver_earnings  NUMERIC(12,2),
    cancellation_fee NUMERIC(12,2),
    rider_rating_given SMALLINT,
    started_at       TIMESTAMPTZ,
    ended_at         TIMESTAMPTZ,
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_dth_driver_time ON driver_trip_history(driver_id, updated_at DESC);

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
CREATE INDEX ix_outbox_unpublished_d ON outbox(created_at) WHERE published_at IS NULL;

CREATE TABLE processed_event (
    event_id     UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

`ck_drv_busy_trip` is the interesting one: it makes "`BUSY` if and only if there is an active trip" impossible to violate, so a bug that frees a driver without clearing the trip id fails loudly at the database instead of silently stranding a rider.

### 3.3 Availability state machine

```
OFFLINE  ──► AVAILABLE      (requires verification_status = 'VERIFIED' and ≥1 vehicle)
AVAILABLE ──► OFFLINE
AVAILABLE ──► BUSY          (only via the ride.matched consumer, never via HTTP)
BUSY      ──► AVAILABLE     (only via the trip.status.changed consumer on a terminal status)
BUSY      ──► OFFLINE       FORBIDDEN → 409
OFFLINE   ──► BUSY          FORBIDDEN → 409
```

Transitions to and from `BUSY` are **event-driven only**. A driver must not be able to go offline mid-trip and strand a rider, and must not be able to mark themselves busy to dodge offers.

Driver-earnings split: `driver_earnings = round(fare × 0.80, 2)` — an 80/20 split, `HALF_UP`. Put the `0.80` in configuration (`pathayam.driver.earnings-share`), not inline.

### 3.4 Endpoints

Base path `/drivers`. Role `DRIVER` (or `ADMIN`).

| Method | Path | Behaviour |
|---|---|---|
| `POST` | `/drivers/me` | Upsert own profile. `201`/`200`. `409` on duplicate license. |
| `GET` | `/drivers/me` | Profile + `rating` (null when unrated), `acceptanceRate` (null when `offersReceived = 0`), `availability`, `totalTrips`, `lifetimeEarnings`. |
| `POST` | `/drivers/me/vehicles` | Add a vehicle. `409` on duplicate plate (case/space-insensitive). Max 3 vehicles. First vehicle is automatically `is_primary`. |
| `GET` | `/drivers/me/vehicles` | List. |
| `PATCH` | `/drivers/me/vehicles/{id}/primary` | Make primary. Must clear the previous primary **in the same transaction** or the partial unique index rejects it. |
| `DELETE` | `/drivers/me/vehicles/{id}` | `409` if it is the only vehicle **and** availability is not `OFFLINE`. `409` if it is the primary and another exists (promote first). |
| `POST` | `/drivers/me/documents` | Upload a document reference. Upsert on `(driver_id, doc_type)`. |
| `GET` | `/drivers/me/documents` | List with status and expiry. |
| `PATCH` | `/drivers/{id}/verify` | `ADMIN` only. Body `{"status":"VERIFIED"}` or `{"status":"REJECTED","reason":"…"}`. |
| `PATCH` | `/drivers/me/status` | Body `{"availability":"AVAILABLE"}` or `{"availability":"OFFLINE"}`. Enforces §3.3. Publishes `driver.availability.changed`. |
| `POST` | `/drivers/me/location` | Location ping (see §3.5). |
| `GET` | `/drivers/me/trips` | Paginated history read model. |
| `GET` | `/drivers/me/earnings` | Query `from`, `to` (ISO dates, `to` exclusive, max range 366 days). Returns `{ "from":"…","to":"…","tripCount":18,"grossFare":"4210.00","earnings":"3368.00","currency":"BDT" }`. |
| `GET` | `/drivers/nearby` | `ADMIN` only. Query `latitude`, `longitude`, `radiusKm` (default 3, max 20), `vehicleType` optional, `limit` (default 20, max 100). See §3.6. |

### 3.5 Location ping

```
POST /drivers/me/location
{ "latitude":23.780636,"longitude":90.419325,"headingDegrees":145.0,"speedKph":32.4,
  "recordedAt":"2026-08-14T10:15:30.123Z" }
```

Rules:
- `204 No Content`. Never return a body — this endpoint fires every few seconds.
- Reject if `availability = 'OFFLINE'` → `409`. An offline driver has no business broadcasting a position.
- **Drop stale pings:** if `recordedAt <= driver_locations.recorded_at`, return `204` and change nothing. Mobile clients retry and reorder; without this guard a driver's marker jumps backwards on the rider's map.
- **Reject future pings:** `recordedAt > now() + 30 s` → `400`. A device with a broken clock would otherwise poison the freshness window permanently.
- Upsert into `driver_locations` (`INSERT … ON CONFLICT (driver_id) DO UPDATE`).
- Publish `pathayam.driver.location.updated`, key `driverId`.
- **Throttle the publish, not the write.** Persist every accepted ping, but publish to the `pathayam.events` exchange (routing key `pathayam.driver.location.updated`) at most once every 3 s per driver (keep a `ConcurrentHashMap<UUID, Instant>` of last-published times). 200 drivers pinging every second is 200 msg/s of pure noise for Matching; the read model does not need sub-3-second freshness.
- Broadcast to WebSocket subscribers (§3.7) on every accepted ping.

### 3.6 Nearby-driver query

No PostGIS. Bounding-box prefilter in SQL, exact haversine in Java:

```sql
SELECT d.id, d.rating_sum, d.rating_count, l.latitude, l.longitude, l.recorded_at, v.vehicle_type
FROM driver_locations l
JOIN drivers d  ON d.id = l.driver_id
JOIN vehicles v ON v.driver_id = d.id AND v.is_primary = TRUE
WHERE d.availability = 'AVAILABLE'
  AND d.verification_status = 'VERIFIED'
  AND l.recorded_at > now() - INTERVAL '60 seconds'
  AND l.latitude  BETWEEN :minLat AND :maxLat
  AND l.longitude BETWEEN :minLon AND :maxLon
  AND (:vehicleType IS NULL OR v.vehicle_type = :vehicleType)
LIMIT 500;
```

Bounding box:
```
latDelta = radiusKm / 111.32
lonDelta = radiusKm / (111.32 * cos(toRadians(latitude)))
```

Then filter the ≤500 rows with the exact haversine, sort by distance, take `limit`.

**Edge case you must handle:** near the poles `cos(latitude)` approaches 0 and `lonDelta` explodes to infinity. Clamp `lonDelta` to 180 when `abs(latitude) > 89`. Also handle **antimeridian wrap** — if `minLon < -180` or `maxLon > 180`, split into two ranges with an `OR`. Dhaka never hits either, but a test with `latitude = 89.9` and `longitude = 179.9` must not produce `NaN`, `Infinity`, or an empty result where a driver exists.

The 60-second freshness filter matters: a driver whose phone died an hour ago is still `AVAILABLE` in the row but is not actually there.

### 3.7 WebSocket live tracking

Spring `spring-boot-starter-websocket`, STOMP over SockJS.

```java
@Configuration @EnableWebSocketMessageBroker
public class WsConfig implements WebSocketMessageBrokerConfigurer {
    public void registerStompEndpoints(StompEndpointRegistry r) {
        r.addEndpoint("/ws/driver-location")
         .setAllowedOriginPatterns("${FRONTEND_ORIGIN:http://localhost:3000}")
         .withSockJS();
    }
    public void configureMessageBroker(MessageBrokerRegistry r) {
        r.enableSimpleBroker("/topic");
        r.setApplicationDestinationPrefixes("/app");
    }
}
```

- Destination: `/topic/trip/{tripId}/driver-location`.
- Payload: `{ "driverId":"uuid","latitude":23.78,"longitude":90.42,"headingDegrees":145.0,"speedKph":32.4,"recordedAt":"…Z" }`.
- Broadcast on every accepted location ping, for the driver's `active_trip_id`. If `active_trip_id` is null, broadcast nothing — an idle driver's position is not public.

**Authorisation on subscribe — required.** Add a `ChannelInterceptor` on `SUBSCRIBE` frames: parse the `{tripId}` from the destination and reject unless the principal is that trip's rider or driver. **Without this, any authenticated user can subscribe to any trip and follow a stranger around the city in real time.** The trip↔participant mapping comes from your own `driver_trip_history` table, so it needs no other service.

In `jwks` mode, read the token from the STOMP `CONNECT` frame's `Authorization` header (`StompHeaderAccessor.getFirstNativeHeader`). In `dev` mode, read `X-User-Id`.

Note in your README: the in-memory `SimpleBroker` is single-instance. Scaling the service would need an external AMQP relay (e.g., the RabbitMQ STOMP plugin). Naming a known limit is worth marks; pretending it does not exist is not.

### 3.8 Consumers

| Topic | Action |
|---|---|
| `ride.matched` | If `drivers.id = payload.driverId` and availability is `AVAILABLE` → set `BUSY`, `active_trip_id = tripId`, increment `offers_received` and `offers_accepted`. Insert `driver_trip_history` row with `status='MATCHED'`. If the driver is already `BUSY` with a *different* trip → log ERROR and **do not overwrite**; this means package C's double-assignment guard failed and you must not compound it. |
| `trip.status.changed` | Upsert `driver_trip_history`. On a terminal status (`COMPLETED`, `PAID`, any `CANCELLED_*`) and if `active_trip_id = tripId` → set `availability='AVAILABLE'`, `active_trip_id=NULL`, and publish `driver.availability.changed`. Increment `total_trips` only on `COMPLETED`/`PAID`. Apply the same monotonic status-ordinal guard as Rider (§2.5). |
| `trip.rated` | `direction='RIDER_TO_DRIVER'` → add to `rating_sum`, increment `rating_count`. `direction='DRIVER_TO_RIDER'` → set `driver_trip_history.rider_rating_given`. |
| `payment.settled` | `status='SUCCEEDED'` → set `driver_trip_history.fare` and `driver_earnings = round(amount × 0.80, 2)`; add to `drivers.lifetime_earnings`. `status='FAILED'` → set earnings to 0 and leave `lifetime_earnings` alone. `status='REFUNDED'` → subtract the previously credited earnings for that trip (compute from the stored `driver_earnings`, then zero it — never recompute from `amount`, which may differ). |

`driver.availability.changed` payload (you produce it):
```json
{ "driverId":"uuid","status":"AVAILABLE","vehicleType":"CAR",
  "rating":4.72,"acceptanceRate":0.88,"changedAt":"…Z" }
```
- `vehicleType` = the primary vehicle's type.
- `rating` = `ratingSum / ratingCount` rounded to 2 dp; send **`4.5` when `ratingCount = 0`** (a neutral prior), not `0.0` and not `null`. Matching scores on this field and a 0.0 would blacklist every new driver forever. Document the choice in a comment.
- `acceptanceRate` = `offersAccepted / offersReceived`; send **`1.0` when `offersReceived = 0`** for the same reason.

---

## 4. Edge cases — every one needs a test

### Rider Service

| # | Case | Required behaviour |
|---|---|---|
| B1 | Second `POST /riders/me/requests` while one is `PENDING` | `409`, driven by the unique index (test with two concurrent threads) |
| B2 | Pickup = dropoff exactly | `400` "too close" |
| B3 | Pickup and dropoff 40 m apart | `400` (threshold is 50 m) |
| B4 | Distance 150 km | `400` |
| B5 | `latitude = 91` | `400` (bean validation, before it reaches the DB constraint) |
| B6 | `latitude` absent | `400`, not a `NullPointerException` |
| B7 | `vehicleType = "HELICOPTER"` | `400` with the allowed values in the message |
| B8 | Cancel a `PENDING` request | `204`, `ride.cancelled` published exactly once |
| B9 | Cancel a `MATCHED` request | `409` "cancel the trip instead" |
| B10 | Cancel an already-`CANCELLED` request | `409`, no second event |
| B11 | Cancel another rider's request | `404`, not `403` |
| B12 | `ride.matched` arrives for a request the rider just cancelled | Request stays `CANCELLED`; WARN logged; compensating `ride.cancelled` emitted |
| B13 | Same `ride.matched` `eventId` delivered twice | Second is a no-op; `total_trips` incremented at most once |
| B14 | `trip.status.changed` arrives `COMPLETED` then a replayed `ONGOING` | Read model stays `COMPLETED` (monotonic ordinal guard) |
| B15 | `payment.settled` arrives before `trip.status.changed COMPLETED` | Upsert creates the row; the later status event does not null out `fare` |
| B16 | `trip.rated` with `score = 0` or `6` | Rejected at the consumer; DLT; aggregates unchanged |
| B17 | Rating average for a rider with `ratingCount = 0` | `null` in the response, no divide-by-zero |
| B18 | 21st saved location | `409` |
| B19 | Duplicate saved-location label | `409` |
| B20 | `size = 10000` on a list endpoint | Clamped to 100 |
| B21 | Two history rows with the same `updated_at` | Pagination stable — sort includes `trip_id` as tie-breaker |
| B22 | Fare estimate for a 0.06 km trip | Returns `MINIMUM_FARE` = `"80.00"` |
| B23 | Fare estimate arithmetic | `6.482 km` → subtotal `50 + 142.604 + 2×16 = 224.604` → `"224.60"`. Assert the exact string, and assert `BigDecimal.scale() == 2` |
| B24 | Outbox poller crashes between publish and `published_at` update | Event republished on restart; consumers dedupe via `processed_event` |
| B25 | Two outbox poller instances | `FOR UPDATE SKIP LOCKED` means each row is published exactly once |

### Driver Service

| # | Case | Required behaviour |
|---|---|---|
| B26 | Go `AVAILABLE` while `verification_status = 'PENDING'` | `409` "driver not verified" |
| B27 | Go `AVAILABLE` with zero vehicles | `409` |
| B28 | Go `OFFLINE` while `BUSY` | `409` — must not be able to strand a rider |
| B29 | `PATCH /drivers/me/status` with `{"availability":"BUSY"}` | `400` — `BUSY` is event-driven only, never client-settable |
| B30 | Duplicate plate `"DHA 12-3456"` vs `"dha12-3456"` | `409` (normalised unique index) |
| B31 | Delete the primary vehicle while another exists | `409` "promote another vehicle first" |
| B32 | Delete the only vehicle while `AVAILABLE` | `409` |
| B33 | Make a second vehicle primary | Old primary cleared in the same transaction; partial unique index never violated |
| B34 | 4th vehicle | `409` |
| B35 | Location ping while `OFFLINE` | `409` |
| B36 | Two pings, the second with an **older** `recordedAt` | `204`, stored row unchanged |
| B37 | Ping with `recordedAt` 5 minutes in the future | `400` |
| B38 | Ping with `speedKph = -5` or `headingDegrees = 400` | `400` |
| B39 | 10 pings in 3 seconds | 10 DB writes, **at most 1** RabbitMQ publish |
| B40 | `GET /drivers/nearby` at `latitude = 89.9` | No `NaN`/`Infinity`; `lonDelta` clamped |
| B41 | `GET /drivers/nearby` at `longitude = 179.9, radiusKm = 20` | Antimeridian wrap handled with a split range |
| B42 | Driver last seen 3 minutes ago | Excluded from `nearby` (60 s freshness filter) |
| B43 | `radiusKm = 500` | Clamped/rejected at 20 |
| B44 | `ride.matched` for a driver already `BUSY` on another trip | ERROR logged, state unchanged, no overwrite |
| B45 | `trip.status.changed → CANCELLED_BY_RIDER` | Driver freed to `AVAILABLE`, `active_trip_id` cleared, `total_trips` **not** incremented |
| B46 | `trip.status.changed → PAID` after `COMPLETED` | `total_trips` incremented exactly once across both events |
| B47 | Driver freed twice (duplicate terminal events) | `availability` stays `AVAILABLE`; only one `driver.availability.changed` published |
| B48 | Driver with `ratingCount = 0` published in `availability.changed` | `rating: 4.5`, not `0.0` |
| B49 | Driver with `offersReceived = 0` | `acceptanceRate: 1.0`, not `NaN` |
| B50 | `payment.settled → REFUNDED` | `lifetime_earnings` decremented by exactly the previously credited amount; never goes negative |
| B51 | WebSocket subscribe to `/topic/trip/{someone-elses-trip}/driver-location` | Subscription rejected |
| B52 | WebSocket connect with no credentials | `CONNECT` rejected |
| B53 | Location ping while `active_trip_id` is null | Persisted, no WebSocket broadcast |
| B54 | Earnings query with `from > to` | `400` |
| B55 | Earnings query spanning 2 years | `400` (max 366 days) |
| B56 | Earnings for a driver with no trips | `{"tripCount":0,"grossFare":"0.00","earnings":"0.00"}`, not `null` |

---

## 5. Test plan

Tooling: JUnit 5, AssertJ, Mockito, `spring-boot-starter-test`, Testcontainers (`postgresql`, `rabbitmq`), `spring-rabbit-test`, `jacoco`.

### 5.1 Unit tests (no Spring context)

| Class | Tests |
|---|---|
| `GeoUtils` | Known Dhaka pair matches a reference value to 3 dp; identical points → 0.0; antipodal → ~20015 km; pole clamping; antimeridian split |
| `FareEstimator` | B22, B23; scale is exactly 2; `HALF_UP` at `.005`; surge applied once |
| `RideRequestStateMachine` | Every legal and illegal transition from the §2.4 table |
| `DriverAvailabilityStateMachine` | Every transition in §3.3, including B28/B29 |
| `StatusOrdinalGuard` | B14 — lower ordinal never overwrites higher |
| `LocationFreshnessValidator` | B36, B37 |
| `PublishThrottle` | B39 — 10 calls in 3 s yields 1 publish |
| `EarningsCalculator` | 80/20 split rounds `HALF_UP`; refund reversal is exact |

### 5.2 Slice tests

- `@WebMvcTest` per controller with a mocked service: status codes and the exact error-envelope shape for every documented failure.
- `@DataJpaTest` + Testcontainers Postgres: `uq_one_pending_per_rider`, `uq_vehicles_plate` normalisation, `uq_vehicles_primary`, `ck_drv_busy_trip`, the nearby bounding-box query.

### 5.3 Integration tests (Testcontainers Postgres + RabbitMQ)

| Test | Assertion |
|---|---|
| `RideRequestLifecycleIT` | create → `ride.requested` on the topic with the exact envelope → cancel → `ride.cancelled` |
| `OnePendingRequestIT` | 10 threads request concurrently → exactly 1 `201`, 9 `409` |
| `OutboxPublisherIT` | insert an outbox row directly → poller publishes within 2 s → `published_at` set; kill and restart mid-flight → republished, not lost |
| `RiderMatchConsumerIT` | publish `ride.matched` → request `MATCHED` + history row; publish the identical envelope again → no change |
| `RiderCancelRaceIT` | cancel, then publish `ride.matched` → request stays `CANCELLED`, compensating event emitted |
| `DriverAvailabilityIT` | verify → add vehicle → go `AVAILABLE` → `driver.availability.changed` published with `rating: 4.5` |
| `DriverBusyLifecycleIT` | `ride.matched` → `BUSY`; `trip.status.changed COMPLETED` → `AVAILABLE`, `active_trip_id` null, `total_trips = 1`; replay both → still 1 |
| `NearbyDriverIT` | seed 5 drivers at known coordinates → radius query returns the right 3 in ascending distance order; a stale driver is excluded |
| `LocationThrottleIT` | 10 pings in 3 s → 10 rows updated, 1 RabbitMQ message |
| `WebSocketAuthIT` | subscribe as the trip's rider → receives; subscribe as a third party → rejected |
| `DltIT` | malformed JSON delivered to `pathayam.trip.status.changed` queue → lands on `pathayam.driver.trip.status.changed.dlq`; the next valid message is still processed |

### 5.4 Smoke script

`scripts/smoke-b.sh`, all in `dev` mode with `-H "X-User-Id: <uuid>" -H "X-User-Roles: RIDER"`:

```bash
curl -s -XPOST localhost:8083/riders/me -H 'Content-Type: application/json' -H "X-User-Id: 11111111-1111-4111-8111-111111111111" -H 'X-User-Roles: RIDER' -d '{"fullName":"Rider One","phone":"+8801700000001","email":"r1@test.com"}'
```
```bash
curl -s -XPOST localhost:8083/riders/me/requests -H 'Content-Type: application/json' -H "X-User-Id: 11111111-1111-4111-8111-111111111111" -H 'X-User-Roles: RIDER' -d '{"pickupLatitude":23.780636,"pickupLongitude":90.419325,"pickupAddress":"Gulshan 1","dropoffLatitude":23.750890,"dropoffLongitude":90.393500,"dropoffAddress":"Dhanmondi 27","vehicleType":"CAR"}'
```
```bash
curl -s "localhost:8084/drivers/nearby?latitude=23.78&longitude=90.42&radiusKm=3" -H "X-User-Id: 99999999-9999-4999-8999-999999999999" -H 'X-User-Roles: ADMIN'
```

---

## 6. Deliverables checklist

- [ ] `services/rider-service` — every endpoint in §2.4, Flyway `V1`, outbox + poller, all five consumers, monotonic status guard
- [ ] `services/driver-service` — every endpoint in §3.4, Flyway `V1`, availability machine, location ingest with staleness/future guards + publish throttle, nearby query with pole/antimeridian handling, WebSocket with subscribe authorisation, all four consumers
- [ ] `pathayam.security.mode=dev` works with nothing else running
- [ ] Both services publish and consume the frozen envelope byte-for-byte (assert on the serialised JSON in a test, not just on the DTO)
- [ ] Every consumer is idempotent, proven by a replay test
- [ ] `Dockerfile` per service (multi-stage `maven:3.9-eclipse-temurin-21` → `eclipse-temurin:21-jre-alpine`)
- [ ] Every edge case B1–B56 has a test
- [ ] `mvn clean verify` green from a clean clone; JaCoCo ≥ 70% on service/domain classes
- [ ] `git log --format='%an <%ae>%n%b' | grep -iE 'claude|anthropic|co-authored|generated with'` prints nothing
