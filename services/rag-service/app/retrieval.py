"""Hybrid retrieval: pgvector similarity + Postgres full-text, fused by reciprocal rank.

Why RRF rather than adding the two scores: cosine similarity and ts_rank live on
incomparable scales, so combining them by value needs a weighting factor that cannot be
justified from anything. RRF only looks at positions, so no such factor exists.
"""
from __future__ import annotations

from collections import defaultdict
from collections.abc import Sequence
from dataclasses import dataclass, replace

from sqlalchemy import text
from sqlalchemy.orm import Session

VECTOR_CANDIDATES = 20
KEYWORD_CANDIDATES = 20
RRF_K = 60
TOP_K = 6
CONTEXT_TOKEN_BUDGET = 3000
# Below this cosine similarity a chunk is noise rather than a weak match. Measured
# against this corpus with all-MiniLM-L6-v2, top-1 similarity by query kind:
#
#   English questions the corpus answers   0.32 – 0.71
#   Bengali questions the corpus answers   0.26 – 0.27   (the model is English-trained)
#   gibberish and off-topic questions     -0.00 – 0.19
#
# 0.22 sits in the gap, so a Bengali question still retrieves and gibberish does not.
# Re-measure and move it if the corpus or the embedding model changes.
SIMILARITY_FLOOR = 0.22

# ORDER BY the distance operator ascending — that is what uses the HNSW index. Ordering
# by `1 - (embedding <=> :qvec)` descending returns the same rows and silently becomes a
# sequential scan, because Postgres cannot see through the arithmetic.
_VECTOR_SQL = text("""
    SELECT c.id, c.content, c.heading_path, c.token_count, d.title, d.source,
           1 - (c.embedding <=> CAST(:qvec AS vector)) AS similarity
    FROM chunks c JOIN documents d ON d.id = c.document_id
    WHERE (c.user_id IS NULL OR c.user_id = CAST(:caller_id AS uuid))
    ORDER BY c.embedding <=> CAST(:qvec AS vector)
    LIMIT :limit
""")

_KEYWORD_SQL = text("""
    SELECT c.id, c.content, c.heading_path, c.token_count, d.title, d.source,
           ts_rank(c.tsv, plainto_tsquery('english', :q)) AS rank
    FROM chunks c JOIN documents d ON d.id = c.document_id
    WHERE c.tsv @@ plainto_tsquery('english', :q)
      AND (c.user_id IS NULL OR c.user_id = CAST(:caller_id AS uuid))
    ORDER BY rank DESC, c.id
    LIMIT :limit
""")


@dataclass(frozen=True)
class Hit:
    chunk_id: str
    content: str
    heading_path: str
    title: str
    source: str
    token_count: int
    similarity: float | None = None
    keyword_score: float | None = None
    vector_rank: int | None = None
    keyword_rank: int | None = None
    fused_score: float = 0.0


def to_vector_literal(vector: Sequence[float]) -> str:
    """pgvector's text input format. Bound as a string and cast in SQL so no psycopg
    type adapter has to be registered on every connection."""
    return "[" + ",".join(repr(float(x)) for x in vector) + "]"


def _row_to_hit(row) -> Hit:
    return Hit(chunk_id=str(row.id), content=row.content, heading_path=row.heading_path or "",
               title=row.title, source=row.source, token_count=row.token_count)


def vector_search(session: Session, query_vector: Sequence[float], caller_id: str | None,
                  limit: int = VECTOR_CANDIDATES) -> list[Hit]:
    rows = session.execute(_VECTOR_SQL, {"qvec": to_vector_literal(query_vector),
                                         "caller_id": caller_id, "limit": limit}).all()
    # Rank after the floor, not before. A rank that counts rows the caller never sees
    # would disagree with the fused score computed from list position.
    kept = [r for r in rows if float(r.similarity) >= SIMILARITY_FLOOR]
    return [replace(_row_to_hit(r), similarity=float(r.similarity), vector_rank=i)
            for i, r in enumerate(kept, start=1)]


def keyword_search(session: Session, question: str, caller_id: str | None,
                   limit: int = KEYWORD_CANDIDATES) -> list[Hit]:
    rows = session.execute(_KEYWORD_SQL, {"q": question, "caller_id": caller_id, "limit": limit}).all()
    return [replace(_row_to_hit(r), keyword_score=float(r.rank), keyword_rank=i)
            for i, r in enumerate(rows, start=1)]


def rrf_scores(ranked_lists: Sequence[Sequence[str]], k: int = RRF_K) -> dict[str, float]:
    """score(chunk) = sum over the lists containing it of 1 / (k + its 1-based rank).
    A chunk present in only one list is still scored — it just gets one term."""
    scores: dict[str, float] = defaultdict(float)
    for ranked in ranked_lists:
        for rank, chunk_id in enumerate(ranked, start=1):
            scores[chunk_id] += 1.0 / (k + rank)
    return dict(scores)


def fuse(vector_hits: Sequence[Hit], keyword_hits: Sequence[Hit], k: int = RRF_K) -> list[Hit]:
    """Merge the two ranked lists. Ties break on chunk_id so the order is deterministic."""
    scores = rrf_scores([[h.chunk_id for h in vector_hits], [h.chunk_id for h in keyword_hits]], k)
    merged: dict[str, Hit] = {}
    for hit in list(vector_hits) + list(keyword_hits):
        existing = merged.get(hit.chunk_id)
        merged[hit.chunk_id] = hit if existing is None else replace(
            existing,
            similarity=existing.similarity if existing.similarity is not None else hit.similarity,
            keyword_score=existing.keyword_score if existing.keyword_score is not None else hit.keyword_score,
            vector_rank=existing.vector_rank if existing.vector_rank is not None else hit.vector_rank,
            keyword_rank=existing.keyword_rank if existing.keyword_rank is not None else hit.keyword_rank)
    fused = [replace(hit, fused_score=scores[chunk_id]) for chunk_id, hit in merged.items()]
    return sorted(fused, key=lambda h: (-h.fused_score, h.chunk_id))


def apply_context_budget(hits: Sequence[Hit], budget: int = CONTEXT_TOKEN_BUDGET) -> list[Hit]:
    """Cut at a chunk boundary, never inside one. A runaway context is how a chat endpoint
    becomes expensive. The first chunk is always kept, even if it alone blows the budget —
    returning nothing would be worse than returning one oversized block."""
    selected: list[Hit] = []
    total = 0
    for hit in hits:
        if selected and total + hit.token_count > budget:
            break
        selected.append(hit)
        total += hit.token_count
    return selected


def retrieve(session: Session, question: str, query_vector: Sequence[float],
             caller_id: str | None, top_k: int = TOP_K) -> list[Hit]:
    """The whole pipeline. Returns an empty list when the index is empty or nothing clears
    the floor, so the generator can say it does not know rather than inventing an answer."""
    vector_hits = vector_search(session, query_vector, caller_id)
    keyword_hits = keyword_search(session, question, caller_id) if question.strip() else []
    if not vector_hits and not keyword_hits:
        return []
    return apply_context_budget(fuse(vector_hits, keyword_hits)[:top_k])
