-- One database and one owner per service. Nothing is granted across databases: a
-- service that cannot reach another service's tables cannot accidentally couple to
-- them, which is the property the whole decomposition rests on.
--
-- Runs once, on an empty data directory, via the postgres image's
-- /docker-entrypoint-initdb.d hook.

CREATE USER pathayam_identity     WITH PASSWORD 'pathayam_identity';
CREATE USER pathayam_rider        WITH PASSWORD 'pathayam_rider';
CREATE USER pathayam_driver       WITH PASSWORD 'pathayam_driver';
CREATE USER pathayam_matching     WITH PASSWORD 'pathayam_matching';
CREATE USER pathayam_trip         WITH PASSWORD 'pathayam_trip';
CREATE USER pathayam_payment      WITH PASSWORD 'pathayam_payment';
CREATE USER pathayam_notification WITH PASSWORD 'pathayam_notification';
CREATE USER pathayam_rag          WITH PASSWORD 'pathayam_rag';

CREATE DATABASE pathayam_identity     OWNER pathayam_identity;
CREATE DATABASE pathayam_rider        OWNER pathayam_rider;
CREATE DATABASE pathayam_driver       OWNER pathayam_driver;
CREATE DATABASE pathayam_matching     OWNER pathayam_matching;
CREATE DATABASE pathayam_trip         OWNER pathayam_trip;
CREATE DATABASE pathayam_payment      OWNER pathayam_payment;
CREATE DATABASE pathayam_notification OWNER pathayam_notification;
CREATE DATABASE pathayam_rag          OWNER pathayam_rag;

GRANT ALL ON DATABASE pathayam_identity     TO pathayam_identity;
GRANT ALL ON DATABASE pathayam_rider        TO pathayam_rider;
GRANT ALL ON DATABASE pathayam_driver       TO pathayam_driver;
GRANT ALL ON DATABASE pathayam_matching     TO pathayam_matching;
GRANT ALL ON DATABASE pathayam_trip         TO pathayam_trip;
GRANT ALL ON DATABASE pathayam_payment      TO pathayam_payment;
GRANT ALL ON DATABASE pathayam_notification TO pathayam_notification;
GRANT ALL ON DATABASE pathayam_rag          TO pathayam_rag;

-- Nobody but the owner may create objects in the public schema of their database.
REVOKE ALL ON SCHEMA public FROM PUBLIC;

-- vector and pg_trgm exist only where they are used. Extensions are per-database and
-- creating them requires superuser, so they are installed here rather than by the
-- service's own migration.
\connect pathayam_rag
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;
GRANT ALL ON SCHEMA public TO pathayam_rag;
