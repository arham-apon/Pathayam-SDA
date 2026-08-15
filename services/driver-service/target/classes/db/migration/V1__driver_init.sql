CREATE TABLE drivers (
    id                 UUID PRIMARY KEY,
    full_name          VARCHAR(120) NOT NULL,
    phone              VARCHAR(20)  NOT NULL,
    email              VARCHAR(254) NOT NULL,
    license_number     VARCHAR(40)  NOT NULL,
    verification_status VARCHAR(12) NOT NULL DEFAULT 'PENDING',
    availability       VARCHAR(12)  NOT NULL DEFAULT 'OFFLINE',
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
    CONSTRAINT ck_drv_busy_trip CHECK (
        (availability = 'BUSY' AND active_trip_id IS NOT NULL)
        OR (availability <> 'BUSY' AND active_trip_id IS NULL))
);
CREATE UNIQUE INDEX uq_drivers_license_number ON drivers(upper(license_number));

CREATE TABLE vehicles (
    id             UUID PRIMARY KEY,
    driver_id      UUID        NOT NULL REFERENCES drivers(id) ON DELETE CASCADE,
    vehicle_type   VARCHAR(20) NOT NULL,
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
    doc_type      VARCHAR(30) NOT NULL,
    reference     VARCHAR(120) NOT NULL,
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
