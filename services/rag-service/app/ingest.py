"""Corpus ingest.

Two properties matter more than speed here:

  * **Idempotence.** A document whose sha256 is unchanged is skipped entirely, so
    re-running ingest costs one hash per file and rewrites nothing.
  * **No orphans.** When a document *has* changed, its chunks are deleted and
    reinserted inside one transaction. Updating chunks in place leaves rows from
    the previous version behind, and retrieval then quietly serves stale text.

Run as `python -m app.ingest`, or through POST /assistant/admin/ingest.
"""
from __future__ import annotations

import hashlib
import uuid
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path

from sqlalchemy import delete, select
from sqlalchemy.orm import Session

from app.chunking import chunk_document
from app.config import get_settings
from app.db import Chunk, Document, IngestRun
from app.embeddings import embed_texts

DOC_TYPES = {"faq": "FAQ", "safety": "GUIDE", "driver-onboarding": "GUIDE"}


@dataclass
class IngestResult:
    run_id: str
    documents_seen: int
    documents_changed: int
    chunks_written: int
    status: str
    error: str | None = None


def corpus_dir() -> Path:
    configured = Path(get_settings().corpus_dir)
    return configured if configured.is_absolute() else Path(__file__).resolve().parents[1] / configured


def content_hash(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def title_of(text: str, fallback: str) -> str:
    for line in text.splitlines():
        if line.startswith("# "):
            return line[2:].strip()[:200]
    return fallback


def doc_type_of(stem: str) -> str:
    return DOC_TYPES.get(stem, "POLICY")


def write_chunks(session: Session, document: Document, text: str) -> int:
    """Delete-then-insert, inside the caller's transaction."""
    session.execute(delete(Chunk).where(Chunk.document_id == document.id))
    chunks = chunk_document(text)
    if not chunks:
        return 0
    vectors = embed_texts([c.content for c in chunks])
    session.add_all([
        Chunk(id=uuid.uuid4(), document_id=document.id, user_id=document.user_id,
              chunk_index=chunk.index, content=chunk.content, token_count=chunk.token_count,
              heading_path=chunk.heading_path, embedding=vector)
        for chunk, vector in zip(chunks, vectors)])
    return len(chunks)


def upsert_document(session: Session, *, source: str, title: str, doc_type: str,
                    text: str, user_id: uuid.UUID | None = None) -> tuple[Document, bool]:
    """Returns (document, changed). `changed` is False when the content hash matches,
    which is what makes re-ingest cheap."""
    digest = content_hash(text)
    existing = session.scalar(
        select(Document).where(Document.source == source, Document.user_id.is_(user_id)
                               if user_id is None else Document.user_id == user_id))
    if existing is not None and existing.content_hash == digest:
        return existing, False
    if existing is None:
        document = Document(id=uuid.uuid4(), source=source, title=title, doc_type=doc_type,
                            user_id=user_id, content_hash=digest, version=1)
        session.add(document)
        session.flush()
        return document, True
    existing.title, existing.doc_type = title, doc_type
    existing.content_hash = digest
    existing.version += 1
    existing.updated_at = datetime.now(timezone.utc)
    session.flush()
    return existing, True


def ingest_corpus(session: Session, directory: Path | None = None) -> IngestResult:
    directory = directory or corpus_dir()
    run = IngestRun(id=uuid.uuid4(), status="RUNNING")
    session.add(run)
    session.commit()

    seen = changed = written = 0
    try:
        for path in sorted(directory.glob("*.md")):
            seen += 1
            text = path.read_text(encoding="utf-8")
            source = f"corpus/{path.name}"
            document, is_changed = upsert_document(
                session, source=source, title=title_of(text, path.stem),
                doc_type=doc_type_of(path.stem), text=text)
            if not is_changed:
                continue
            changed += 1
            written += write_chunks(session, document, text)
        run.documents_seen, run.documents_changed, run.chunks_written = seen, changed, written
        run.status, run.finished_at = "SUCCEEDED", datetime.now(timezone.utc)
        session.commit()
    except Exception as exc:  # the run row is the audit trail — record the failure
        session.rollback()
        run = session.get(IngestRun, run.id)
        run.status, run.error = "FAILED", str(exc)[:2000]
        run.finished_at = datetime.now(timezone.utc)
        session.commit()
        return IngestResult(str(run.id), seen, changed, written, "FAILED", str(exc))

    return IngestResult(str(run.id), seen, changed, written, "SUCCEEDED")


def trip_summary_text(trip: dict) -> str:
    """One paragraph per trip. This is what makes 'how much did I spend last month?'
    answerable through retrieval instead of a tool call."""
    fare = trip.get("fare") or trip.get("estimatedFare") or "unknown"
    completed = (trip.get("completedAt") or trip.get("requestedAt") or "")[:10]
    return (f"# Trip {trip.get('tripId')}\n\n"
            f"## Trip record\n\n"
            f"On {completed} you took a {trip.get('vehicleType', 'CAR')} trip from "
            f"{trip.get('pickupAddress', 'an unknown pickup point')} to "
            f"{trip.get('dropoffAddress', 'an unknown destination')}. "
            f"The trip covered {trip.get('distanceKm', 0)} km, took about "
            f"{trip.get('durationMinutes', 0)} minutes, and the final status was "
            f"{trip.get('status', 'UNKNOWN')}. The fare was BDT {fare}.")


def index_trip(session: Session, trip: dict, user_id: uuid.UUID) -> int:
    """Write one PERSONAL document scoped to a rider. Called by the seed script after a
    trip reaches a terminal status; consuming AMQP from Python would mean another
    dependency this service does not otherwise need."""
    text = trip_summary_text(trip)
    document, changed = upsert_document(
        session, source=f"trips/{trip.get('tripId')}", title=f"Trip {trip.get('tripId')}",
        doc_type="PERSONAL", text=text, user_id=user_id)
    written = write_chunks(session, document, text) if changed else 0
    session.commit()
    return written


def main() -> None:  # pragma: no cover - CLI entry point
    from app.db import session_scope
    for session in session_scope():
        result = ingest_corpus(session)
        print(f"{result.status}: {result.documents_seen} documents seen, "
              f"{result.documents_changed} changed, {result.chunks_written} chunks written")
        if result.error:
            raise SystemExit(1)


if __name__ == "__main__":  # pragma: no cover
    main()
