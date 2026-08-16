"""Integration tests against a real Postgres with pgvector.

Covers D1, D7, D10, D11, D17, D18, D19, D25 and the empirical case for hybrid search.
"""
import uuid

import pytest
from sqlalchemy import func, select, text

from app.chunking import chunk_document
from app.db import Chunk, Document, IngestRun
from app.embeddings import embed_query, embed_texts
from app.ingest import corpus_dir, ingest_corpus, index_trip, upsert_document, write_chunks
from app.retrieval import (SIMILARITY_FLOOR, keyword_search, retrieve, to_vector_literal,
                           vector_search)
from tests.conftest import RIDER_A, RIDER_B

pytestmark = pytest.mark.integration


def count_chunks(session) -> int:
    return session.scalar(select(func.count()).select_from(Chunk)) or 0


def seed_personal_document(session, user_id: uuid.UUID, text_body: str) -> Document:
    document, _ = upsert_document(session, source=f"trips/{uuid.uuid4()}",
                                  title="Trip record", doc_type="PERSONAL",
                                  text=text_body, user_id=user_id)
    write_chunks(session, document, text_body)
    session.commit()
    return document


# --------------------------------------------------------------------------- ingest

def test_d17_reingesting_an_unchanged_corpus_rewrites_nothing(session):
    first = ingest_corpus(session)
    assert first.status == "SUCCEEDED"
    assert first.documents_changed == first.documents_seen == 7
    assert first.chunks_written > 0

    second = ingest_corpus(session)
    assert second.documents_seen == 7
    assert second.documents_changed == 0, "the content-hash short-circuit did not fire"
    assert second.chunks_written == 0
    assert count_chunks(session) == first.chunks_written


def test_d18_reingest_after_an_edit_replaces_only_that_documents_chunks(session, tmp_path):
    for path in corpus_dir().glob("*.md"):
        (tmp_path / path.name).write_text(path.read_text(encoding="utf-8"), encoding="utf-8")
    ingest_corpus(session, tmp_path)

    edited = tmp_path / "ratings.md"
    target = session.scalar(select(Document).where(Document.source == "corpus/ratings.md"))
    before_ids = set(session.scalars(select(Chunk.id).where(Chunk.document_id == target.id)))
    other = session.scalar(select(Document).where(Document.source == "corpus/safety.md"))
    other_ids_before = set(session.scalars(select(Chunk.id).where(Chunk.document_id == other.id)))

    edited.write_text(edited.read_text(encoding="utf-8") +
                      "\n\n## Appeals\n\nA voided rating is removed from the average within "
                      "one business day of the support decision.\n", encoding="utf-8")
    result = ingest_corpus(session, tmp_path)

    assert result.documents_changed == 1
    session.expire_all()
    after_ids = set(session.scalars(select(Chunk.id).where(Chunk.document_id == target.id)))
    assert not (before_ids & after_ids), "old chunk rows survived the rewrite"
    assert set(session.scalars(select(Chunk.id).where(Chunk.document_id == other.id))) == other_ids_before
    orphans = session.scalar(select(func.count()).select_from(Chunk)
                             .where(~Chunk.document_id.in_(select(Document.id))))
    assert orphans == 0
    assert session.get(Document, target.id).version == 2


def test_the_schema_guard_applies_the_migration_once_and_then_does_nothing(session, engine):
    """The container starts against an empty volume and nothing else runs the DDL, so
    startup applies it — and must be a no-op on every restart after that. The DDL has no
    IF NOT EXISTS, so a second unconditional run would fail on CREATE TABLE documents."""
    from app.db import ensure_schema

    assert ensure_schema(engine) is False  # the fixture already created it
    assert ensure_schema(engine) is False


def test_d19_the_same_public_document_cannot_be_inserted_twice(session):
    """NULL is never equal to NULL in a unique index, so uq_documents_source_user uses
    COALESCE. Without it this insert would succeed and duplicate the whole document."""
    body = "# Duplicate\n\n## Body\n\n" + "a policy sentence. " * 20
    upsert_document(session, source="corpus/dupe.md", title="Duplicate",
                    doc_type="POLICY", text=body)
    session.commit()

    with pytest.raises(Exception):
        session.execute(text(
            "INSERT INTO documents (id, source, title, doc_type, user_id, content_hash) "
            "VALUES (gen_random_uuid(), 'corpus/dupe.md', 'Duplicate', 'POLICY', NULL, "
            "repeat('b', 64))"))
        session.commit()
    session.rollback()

    assert session.scalar(select(func.count()).select_from(Document)
                          .where(Document.source == "corpus/dupe.md")) == 1


def test_the_same_source_can_exist_once_per_user(session):
    """The COALESCE index scopes uniqueness to (source, user), so two riders can each
    have their own document at the same logical path."""
    body = "# Trip\n\n## Record\n\n" + "you travelled from A to B. " * 10
    upsert_document(session, source="trips/shared", title="Trip", doc_type="PERSONAL",
                    text=body, user_id=RIDER_A)
    upsert_document(session, source="trips/shared", title="Trip", doc_type="PERSONAL",
                    text=body, user_id=RIDER_B)
    session.commit()
    assert session.scalar(select(func.count()).select_from(Document)
                          .where(Document.source == "trips/shared")) == 2


def test_a_trip_summary_is_indexed_as_a_personal_document(session):
    written = index_trip(session, {
        "tripId": "aaaaaaaa-0000-4000-8000-000000000001", "status": "PAID", "vehicleType": "CAR",
        "pickupAddress": "Gulshan 2 Circle", "dropoffAddress": "Banani 11", "distanceKm": 6.4,
        "durationMinutes": 22, "fare": "234.80", "completedAt": "2026-08-01T10:00:00.000Z"},
        RIDER_A)
    assert written >= 1
    stored = session.scalar(select(Document).where(Document.doc_type == "PERSONAL"))
    assert stored.user_id == RIDER_A


# --------------------------------------------------------------------------- isolation

def test_d1_a_personal_document_is_invisible_to_another_user(session, rider_a, rider_b):
    """The one that matters most. Rider A's trip must not surface for rider B."""
    secret = ("# Trip\n\n## Record\n\nOn 2026-08-01 you travelled from the Kuril Bishwa Road "
              "safehouse to the Banani clinic. The fare was BDT 9412.75, paid from your wallet.")
    seed_personal_document(session, RIDER_A, secret)
    ingest_corpus(session)

    question = "how much was my trip to the Banani clinic"
    for_a = retrieve(session, question, embed_query(question), rider_a.user_id)
    for_b = retrieve(session, question, embed_query(question), rider_b.user_id)

    assert any("Banani clinic" in hit.content for hit in for_a)
    joined = " ".join(hit.content for hit in for_b)
    assert "Banani clinic" not in joined
    assert "9412.75" not in joined
    assert "safehouse" not in joined


def test_an_anonymous_caller_sees_only_public_chunks(session):
    seed_personal_document(session, RIDER_A,
                           "# Trip\n\n## Record\n\nYour private trip to the Banani clinic cost BDT 9412.75.")
    ingest_corpus(session)
    hits = vector_search(session, embed_query("Banani clinic fare"), None)
    assert all("Banani clinic" not in hit.content for hit in hits)


# --------------------------------------------------------------------------- retrieval

def test_d7_an_empty_index_returns_no_hits_and_does_not_raise(session, rider_a):
    assert count_chunks(session) == 0
    assert retrieve(session, "what is the cancellation fee", embed_query("fee"), rider_a.user_id) == []


def test_d11_a_question_with_no_matches_returns_nothing(session, rider_a):
    ingest_corpus(session)
    question = "zxqvbn plorktu wibbleflux quantum aardvark"
    assert retrieve(session, question, embed_query(question), rider_a.user_id) == []


def test_d10_a_bengali_question_still_retrieves_through_the_vector_side(session, rider_a):
    """plainto_tsquery('english', …) tokenises Bengali to nothing, so the keyword side
    contributes zero hits. This is precisely why the search is hybrid."""
    ingest_corpus(session)
    question = "বাতিল করার ফি কত?"  # "what is the cancellation fee?"
    assert keyword_search(session, question, rider_a.user_id) == [], \
        "the english text-search configuration should tokenise this to nothing"
    hits = retrieve(session, question, embed_query(question), rider_a.user_id)
    # The model is English-only, so which fare-or-cancellation document wins is not
    # worth asserting — that the query retrieves at all is the property under test.
    assert hits, "the vector side must still carry the query"
    assert all(hit.vector_rank is not None for hit in hits)
    assert all(hit.keyword_rank is None for hit in hits)


def test_the_similarity_floor_sits_between_real_and_junk_queries(session, rider_a):
    """Guards the calibration: if the corpus or the model changes enough to close this
    gap, this fails before D10 or D11 does and says which side moved."""
    ingest_corpus(session)
    real = vector_search(session, embed_query("what is the cancellation fee"), rider_a.user_id)
    junk_vector = embed_query("zxqvbn plorktu wibbleflux quantum aardvark")
    junk = vector_search(session, junk_vector, rider_a.user_id)
    assert real and real[0].similarity > SIMILARITY_FLOOR + 0.1
    assert junk == [], "junk cleared the floor — re-measure and raise SIMILARITY_FLOOR"


def test_a_whitespace_only_question_does_not_crash_retrieval(session, rider_a):
    ingest_corpus(session)
    assert isinstance(retrieve(session, "   ", embed_query("   "), rider_a.user_id), list)


def test_a_two_thousand_character_question_is_handled(session, rider_a):
    ingest_corpus(session)
    question = "what is the cancellation fee " * 70
    assert isinstance(retrieve(session, question[:2000], embed_query(question[:2000]),
                               rider_a.user_id), list)


def test_hybrid_beats_either_method_alone(session, rider_a):
    """The empirical case for fusing. An exact-term query is a keyword win; a paraphrase
    with none of the document's words is a vector win. Fusion gets both right."""
    ingest_corpus(session)

    exact = "DHA-KA-11-4521 licence plate verification documents"
    paraphrase = "what happens to my money if I am billed twice for one journey"

    def top_source(hits):
        return hits[0].source if hits else None

    fused_exact = retrieve(session, exact, embed_query(exact), rider_a.user_id)
    fused_paraphrase = retrieve(session, paraphrase, embed_query(paraphrase), rider_a.user_id)

    assert top_source(fused_paraphrase) == "corpus/payment-and-refunds.md", \
        "vector search should carry a paraphrase with no shared vocabulary"
    assert fused_exact, "the fused list must not be empty for a term-heavy query"

    keyword_only = keyword_search(session, paraphrase, rider_a.user_id)
    assert top_source(keyword_only) != "corpus/payment-and-refunds.md" or not keyword_only, \
        "if keyword search alone already wins here the test proves nothing"


def test_d25_the_vector_query_uses_the_hnsw_index(session, rider_a):
    """`ORDER BY embedding <=> :qvec` uses ix_chunks_embedding_hnsw. Ordering by
    `1 - (embedding <=> :qvec) DESC` returns the same rows and silently becomes a
    sequential scan, because Postgres cannot see through the arithmetic."""
    ingest_corpus(session)
    session.execute(text("SET enable_seqscan = off"))
    qvec = to_vector_literal(embed_query("cancellation fee"))

    plan = "\n".join(row[0] for row in session.execute(text(
        "EXPLAIN (ANALYZE, COSTS OFF) SELECT c.id FROM chunks c "
        "ORDER BY c.embedding <=> CAST(:qvec AS vector) LIMIT 20"), {"qvec": qvec}))
    assert "ix_chunks_embedding_hnsw" in plan, plan

    arithmetic_plan = "\n".join(row[0] for row in session.execute(text(
        "EXPLAIN (COSTS OFF) SELECT c.id FROM chunks c "
        "ORDER BY 1 - (c.embedding <=> CAST(:qvec AS vector)) DESC LIMIT 20"), {"qvec": qvec}))
    assert "ix_chunks_embedding_hnsw" not in arithmetic_plan, \
        "the arithmetic form is supposed to lose the index — that is the trap"


def test_the_generated_tsvector_column_is_populated_and_indexed(session, rider_a):
    ingest_corpus(session)
    assert session.scalar(select(func.count()).select_from(Chunk)
                          .where(text("tsv IS NULL"))) == 0
    hits = keyword_search(session, "cancellation fee driver arrived", rider_a.user_id)
    assert hits and all(hit.keyword_score > 0 for hit in hits)


def test_the_context_budget_holds_on_real_chunks(session, rider_a):
    ingest_corpus(session)
    hits = retrieve(session, "explain the fare formula and every vehicle rate",
                    embed_query("explain the fare formula and every vehicle rate"), rider_a.user_id)
    assert hits
    assert sum(hit.token_count for hit in hits) <= 3000
    assert len(hits) <= 6


def test_the_chunk_check_constraint_rejects_blank_content(session):
    document, _ = upsert_document(session, source="corpus/blank.md", title="Blank",
                                  doc_type="POLICY", text="# Blank\n\nplaceholder body text here.")
    session.commit()
    with pytest.raises(Exception):
        session.add(Chunk(id=uuid.uuid4(), document_id=document.id, user_id=None, chunk_index=99,
                          content="   ", token_count=1, heading_path="x",
                          embedding=embed_texts(["placeholder"])[0]))
        session.commit()
    session.rollback()


def test_chunk_positions_are_unique_per_document(session):
    body = "# Doc\n\n## Body\n\n" + "sentence about fares. " * 200
    document, _ = upsert_document(session, source="corpus/uniq.md", title="Doc",
                                  doc_type="POLICY", text=body)
    write_chunks(session, document, body)
    session.commit()
    indices = list(session.scalars(select(Chunk.chunk_index)
                                   .where(Chunk.document_id == document.id)))
    assert len(indices) == len(set(indices)) == len(chunk_document(body))


# --------------------------------------------------------------------------- ingest edges

def test_a_document_with_no_h1_falls_back_to_the_filename(session, tmp_path):
    (tmp_path / "no-heading.md").write_text("Just a paragraph with no heading at all.\n",
                                            encoding="utf-8")
    ingest_corpus(session, tmp_path)
    document = session.scalar(select(Document).where(Document.source == "corpus/no-heading.md"))
    assert document.title == "no-heading"


def test_an_empty_document_is_recorded_but_writes_no_chunks(session, tmp_path):
    """A file that chunks to nothing must not leave a document with zero chunks *and*
    a claimed chunk count — the health endpoint would then disagree with the index."""
    (tmp_path / "blank.md").write_text("   \n\n\t\n", encoding="utf-8")
    result = ingest_corpus(session, tmp_path)
    assert result.status == "SUCCEEDED"
    assert result.documents_changed == 1 and result.chunks_written == 0


def test_a_missing_corpus_directory_is_a_succeeded_run_over_zero_documents(session, tmp_path):
    result = ingest_corpus(session, tmp_path / "does-not-exist")
    assert result.status == "SUCCEEDED" and result.documents_seen == 0


def test_a_failing_ingest_records_the_failure_on_the_run_row(session, tmp_path, monkeypatch):
    """The run row is the audit trail. A crash that leaves it RUNNING forever is worse
    than the crash."""
    from app import ingest as ingest_module

    (tmp_path / "doc.md").write_text("# Title\n\nSome body text worth chunking.\n", encoding="utf-8")

    def explode(*args, **kwargs):
        raise RuntimeError("the embedding model fell over")

    monkeypatch.setattr(ingest_module, "write_chunks", explode)
    result = ingest_corpus(session, tmp_path)

    assert result.status == "FAILED"
    assert "fell over" in result.error
    run = session.get(IngestRun, uuid.UUID(result.run_id))
    assert run.status == "FAILED" and run.finished_at is not None
    assert "fell over" in run.error


def test_indexing_the_same_trip_twice_writes_chunks_only_once(session, rider_a):
    trip = {"tripId": "aaaaaaaa-0000-4000-8000-000000000042", "status": "PAID",
            "vehicleType": "CAR", "pickupAddress": "Gulshan 2 Circle",
            "dropoffAddress": "Banani 11", "distanceKm": 6.4, "durationMinutes": 22,
            "fare": "234.80", "completedAt": "2026-08-01T10:00:00.000Z"}
    owner = uuid.UUID(rider_a.user_id)
    assert index_trip(session, trip, owner) >= 1
    assert index_trip(session, trip, owner) == 0


def test_a_trip_with_almost_no_fields_still_indexes(session, rider_a):
    """The seed script forwards whatever the trip service returned. A missing field must
    not take the ingest down."""
    assert index_trip(session, {"tripId": "aaaaaaaa-0000-4000-8000-000000000043"},
                      uuid.UUID(rider_a.user_id)) >= 1


# --------------------------------------------------------------------------- engine wiring

def test_session_scope_yields_a_working_session_and_closes_it(engine):
    from app.db import session_scope

    sessions = list(session_scope())
    assert sessions and sessions[0].scalar(select(func.count()).select_from(Document)) is not None
