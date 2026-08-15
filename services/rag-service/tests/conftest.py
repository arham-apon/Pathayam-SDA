"""Shared fixtures.

The integration tests run against a real Postgres with pgvector, started by
Testcontainers. SQLite cannot stand in — the whole point of these tests is the
HNSW index, the tsvector column and the COALESCE unique index, none of which exist
outside Postgres. Without Docker they skip rather than silently pass.
"""
from __future__ import annotations

import os
import subprocess
import uuid

import pytest
from sqlalchemy import text

from app import db
from app.auth import Principal

PGVECTOR_IMAGE = os.getenv("PGVECTOR_IMAGE", "pgvector/pgvector:pg16")
RIDER_A = uuid.UUID("11111111-1111-4111-8111-111111111111")
RIDER_B = uuid.UUID("22222222-2222-4222-8222-222222222222")


def docker_available() -> bool:
    try:
        return subprocess.run(["docker", "info"], capture_output=True, timeout=30).returncode == 0
    except (OSError, subprocess.SubprocessError):
        return False


needs_docker = pytest.mark.skipif(not docker_available(),
                                  reason="Docker is not running; Testcontainers cannot start Postgres")


@pytest.fixture(scope="session")
def postgres_url() -> str:
    if not docker_available():
        pytest.skip("Docker is not running")
    from testcontainers.postgres import PostgresContainer
    with PostgresContainer(PGVECTOR_IMAGE, driver="psycopg") as container:
        yield container.get_connection_url()


@pytest.fixture(scope="session")
def engine(postgres_url: str):
    db.configure(postgres_url)
    db.apply_migration()
    yield db.get_engine()


@pytest.fixture
def session(engine):
    """A clean schema for every test — retrieval assertions depend on exactly what
    the test put in the table."""
    with engine.begin() as connection:
        connection.execute(text("TRUNCATE documents, conversations, ingest_runs CASCADE"))
    with db.get_session_factory()() as session:
        yield session


@pytest.fixture
def rider_a() -> Principal:
    return Principal(user_id=str(RIDER_A), roles=["RIDER"], token="mock-access-a")


@pytest.fixture
def rider_b() -> Principal:
    return Principal(user_id=str(RIDER_B), roles=["RIDER"], token="mock-access-b")
