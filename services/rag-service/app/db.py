"""Database engine, session factory and the ORM mapping of migrations/001_rag_init.sql.

The migration is the source of truth for the schema — these classes mirror it so the
CRUD paths stay short. Retrieval does not go through the ORM; it uses the hand-written
SQL in retrieval.py, because the query plan matters there.
"""
from __future__ import annotations

import uuid
from collections.abc import Iterator
from datetime import datetime
from pathlib import Path

from pgvector.sqlalchemy import Vector
from sqlalchemy import (CheckConstraint, Computed, DateTime, ForeignKey, Index, Integer,
                        String, Text, UniqueConstraint, create_engine, func, text)
from sqlalchemy.dialects.postgresql import JSONB, TSVECTOR, UUID as PgUUID
from sqlalchemy.orm import DeclarativeBase, Mapped, Session, mapped_column, sessionmaker

from app.config import get_settings
from app.embeddings import EMBED_DIM

MIGRATION = Path(__file__).resolve().parents[1] / "migrations" / "001_rag_init.sql"


class Base(DeclarativeBase):
    pass


def _uuid_pk() -> Mapped[uuid.UUID]:
    return mapped_column(PgUUID(as_uuid=True), primary_key=True, default=uuid.uuid4)


class Document(Base):
    __tablename__ = "documents"
    id: Mapped[uuid.UUID] = _uuid_pk()
    source: Mapped[str] = mapped_column(String(200), nullable=False)
    title: Mapped[str] = mapped_column(String(200), nullable=False)
    doc_type: Mapped[str] = mapped_column(String(30), nullable=False)
    user_id: Mapped[uuid.UUID | None] = mapped_column(PgUUID(as_uuid=True), nullable=True)
    content_hash: Mapped[str] = mapped_column(String(64), nullable=False)
    version: Mapped[int] = mapped_column(Integer, nullable=False, default=1)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    __table_args__ = (CheckConstraint("doc_type IN ('POLICY','FAQ','GUIDE','PERSONAL')", name="ck_doc_type"),)


class Chunk(Base):
    __tablename__ = "chunks"
    id: Mapped[uuid.UUID] = _uuid_pk()
    document_id: Mapped[uuid.UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("documents.id", ondelete="CASCADE"), nullable=False)
    user_id: Mapped[uuid.UUID | None] = mapped_column(PgUUID(as_uuid=True), nullable=True)
    chunk_index: Mapped[int] = mapped_column(Integer, nullable=False)
    content: Mapped[str] = mapped_column(Text, nullable=False)
    token_count: Mapped[int] = mapped_column(Integer, nullable=False)
    heading_path: Mapped[str | None] = mapped_column(String(300), nullable=True)
    embedding: Mapped[list[float]] = mapped_column(Vector(EMBED_DIM), nullable=False)
    tsv: Mapped[str] = mapped_column(
        TSVECTOR, Computed("to_tsvector('english', content)", persisted=True))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    __table_args__ = (
        UniqueConstraint("document_id", "chunk_index", name="uq_chunk_position"),
        CheckConstraint("length(trim(content)) > 0", name="ck_chunk_nonempty"),
        Index("ix_chunks_user", "user_id"),
    )


class Conversation(Base):
    __tablename__ = "conversations"
    id: Mapped[uuid.UUID] = _uuid_pk()
    user_id: Mapped[uuid.UUID] = mapped_column(PgUUID(as_uuid=True), nullable=False)
    title: Mapped[str | None] = mapped_column(String(160), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())


class Message(Base):
    __tablename__ = "messages"
    id: Mapped[uuid.UUID] = _uuid_pk()
    conversation_id: Mapped[uuid.UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("conversations.id", ondelete="CASCADE"), nullable=False)
    role: Mapped[str] = mapped_column(String(12), nullable=False)
    content: Mapped[str] = mapped_column(Text, nullable=False)
    citations: Mapped[list] = mapped_column(JSONB, nullable=False, default=list)
    tool_calls: Mapped[list] = mapped_column(JSONB, nullable=False, default=list)
    input_tokens: Mapped[int | None] = mapped_column(Integer, nullable=True)
    output_tokens: Mapped[int | None] = mapped_column(Integer, nullable=True)
    latency_ms: Mapped[int | None] = mapped_column(Integer, nullable=True)
    stop_reason: Mapped[str | None] = mapped_column(String(24), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    __table_args__ = (CheckConstraint("role IN ('user','assistant')", name="ck_msg_role"),
                      Index("ix_messages_conv", "conversation_id", "created_at"))


class IngestRun(Base):
    __tablename__ = "ingest_runs"
    id: Mapped[uuid.UUID] = _uuid_pk()
    started_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    finished_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    documents_seen: Mapped[int] = mapped_column(Integer, nullable=False, default=0)
    documents_changed: Mapped[int] = mapped_column(Integer, nullable=False, default=0)
    chunks_written: Mapped[int] = mapped_column(Integer, nullable=False, default=0)
    status: Mapped[str] = mapped_column(String(12), nullable=False, default="RUNNING")
    error: Mapped[str | None] = mapped_column(Text, nullable=True)


_engine = None
_session_factory: sessionmaker[Session] | None = None


def get_engine():
    global _engine
    if _engine is None:
        _engine = create_engine(get_settings().rag_database_url, pool_pre_ping=True, future=True)
    return _engine


def get_session_factory() -> sessionmaker[Session]:
    global _session_factory
    if _session_factory is None:
        _session_factory = sessionmaker(bind=get_engine(), expire_on_commit=False, future=True)
    return _session_factory


def configure(database_url: str) -> None:
    """Point the module at a different database. Used by the Testcontainers fixtures."""
    global _engine, _session_factory
    if _engine is not None:
        _engine.dispose()
    _engine = create_engine(database_url, pool_pre_ping=True, future=True)
    _session_factory = sessionmaker(bind=_engine, expire_on_commit=False, future=True)


def session_scope() -> Iterator[Session]:
    with get_session_factory()() as session:
        yield session


def strip_sql_comments(sql: str) -> str:
    """Line comments are stripped before splitting on ';' — several of them contain a
    semicolon, and a naive split cuts a CREATE TABLE in half. Safe for this migration
    because no string literal in it contains '--'."""
    return "\n".join(line.split("--", 1)[0] for line in sql.splitlines())


def ensure_schema(engine=None) -> bool:
    """Apply the migration if the schema is not there yet, and do nothing if it is.

    Running it twice must be a no-op: the DDL has no IF NOT EXISTS (it is the frozen
    schema from the contract), so the second start would fail on `CREATE TABLE
    documents`. Returns True when the migration actually ran."""
    engine = engine or get_engine()
    with engine.connect() as connection:
        present = connection.execute(text("SELECT to_regclass('public.chunks')")).scalar()
    if present is not None:
        return False
    apply_migration(engine)
    return True


def apply_migration(engine=None) -> None:
    """Run 001_rag_init.sql. Splitting on ';' works because the migration has no
    function bodies or dollar-quoted strings."""
    engine = engine or get_engine()
    sql = strip_sql_comments(MIGRATION.read_text(encoding="utf-8"))
    statements = [s.strip() for s in sql.split(";") if s.strip()]
    with engine.begin() as connection:
        for statement in statements:
            connection.execute(text(statement))
