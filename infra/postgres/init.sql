-- One database and one owner per service. Nothing is granted across databases: a
-- service that cannot reach another service's tables cannot accidentally couple to
-- them, which is the property the whole decomposition rests on.
--
-- The names come from CONTRACTS.md §1: database `pathayam_<service>`, user
-- `<service>_user`. Every service's application.yml already defaults to exactly these,
-- so a developer running one service against this database needs no configuration at
-- all. An earlier version of this file created `pathayam_<service>` as the *user* too,
-- which matched nothing and left every Java service falling back to a user that did
-- not exist.
--
-- Runs once, on an empty data directory, via the postgres image's
-- /docker-entrypoint-initdb.d hook. Changing it means recreating the volume.

CREATE USER identity_user     WITH PASSWORD 'identity_pass';
CREATE USER rider_user        WITH PASSWORD 'rider_pass';
CREATE USER driver_user       WITH PASSWORD 'driver_pass';
CREATE USER matching_user     WITH PASSWORD 'matching_pass';
CREATE USER trip_user         WITH PASSWORD 'trip_pass';
CREATE USER payment_user      WITH PASSWORD 'payment_pass';
CREATE USER notification_user WITH PASSWORD 'notification_pass';
CREATE USER rag_user          WITH PASSWORD 'rag_pass';

CREATE DATABASE pathayam_identity     OWNER identity_user;
CREATE DATABASE pathayam_rider        OWNER rider_user;
CREATE DATABASE pathayam_driver       OWNER driver_user;
CREATE DATABASE pathayam_matching     OWNER matching_user;
CREATE DATABASE pathayam_trip         OWNER trip_user;
CREATE DATABASE pathayam_payment      OWNER payment_user;
CREATE DATABASE pathayam_notification OWNER notification_user;
CREATE DATABASE pathayam_rag          OWNER rag_user;

GRANT ALL ON DATABASE pathayam_identity     TO identity_user;
GRANT ALL ON DATABASE pathayam_rider        TO rider_user;
GRANT ALL ON DATABASE pathayam_driver       TO driver_user;
GRANT ALL ON DATABASE pathayam_matching     TO matching_user;
GRANT ALL ON DATABASE pathayam_trip         TO trip_user;
GRANT ALL ON DATABASE pathayam_payment      TO payment_user;
GRANT ALL ON DATABASE pathayam_notification TO notification_user;
GRANT ALL ON DATABASE pathayam_rag          TO rag_user;

-- Nobody but the owner may create objects in the public schema of their database.
REVOKE ALL ON SCHEMA public FROM PUBLIC;

-- Each owner needs the public schema of its own database, or Flyway cannot create the
-- first table. Granted per-database, so the isolation above still holds.
\connect pathayam_identity
GRANT ALL ON SCHEMA public TO identity_user;
\connect pathayam_rider
GRANT ALL ON SCHEMA public TO rider_user;
\connect pathayam_driver
GRANT ALL ON SCHEMA public TO driver_user;
\connect pathayam_matching
GRANT ALL ON SCHEMA public TO matching_user;
\connect pathayam_trip
GRANT ALL ON SCHEMA public TO trip_user;
\connect pathayam_payment
GRANT ALL ON SCHEMA public TO payment_user;
\connect pathayam_notification
GRANT ALL ON SCHEMA public TO notification_user;

-- vector and pg_trgm exist only where they are used. Extensions are per-database and
-- creating them requires superuser, so they are installed here rather than by the
-- service's own migration.
\connect pathayam_rag
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;
GRANT ALL ON SCHEMA public TO rag_user;
