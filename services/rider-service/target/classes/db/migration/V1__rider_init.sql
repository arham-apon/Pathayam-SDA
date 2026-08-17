CREATE TABLE riders (
    id                UUID PRIMARY KEY,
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
    label        VARCHAR(40)  NOT NULL,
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
    status                 VARCHAR(20)  NOT NULL,
    pickup_latitude        DOUBLE PRECISION NOT NULL,
    pickup_longitude       DOUBLE PRECISION NOT NULL,
    pickup_address         VARCHAR(255) NOT NULL,
    dropoff_latitude       DOUBLE PRECISION NOT NULL,
    dropoff_longitude      DOUBLE PRECISION NOT NULL,
    dropoff_address        VARCHAR(255) NOT NULL,
    vehicle_type           VARCHAR(20)  NOT NULL,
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

CREATE UNIQUE INDEX uq_one_pending_per_rider
    ON ride_requests(rider_id) WHERE status = 'PENDING';

CREATE INDEX ix_rr_rider_time ON ride_requests(rider_id, requested_at DESC);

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
