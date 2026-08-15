"""Sentence-transformer embeddings.

The dimension is frozen at 384 because the `chunks.embedding` column is `vector(384)`
and that is fixed at DDL time. Swapping in a 768-dimension model without a migration
produces a psycopg error at insert time that reads like a driver bug, so the check
happens at load time with a message that names the real problem.
"""
from __future__ import annotations

import threading

from sentence_transformers import SentenceTransformer

MODEL_NAME = "sentence-transformers/all-MiniLM-L6-v2"
EMBED_DIM = 384
BATCH_SIZE = 32

_model: SentenceTransformer | None = None
_lock = threading.Lock()


def load_model(name: str = MODEL_NAME) -> SentenceTransformer:
    """Load and dimension-check a model. Raises rather than returning a mismatch."""
    model = SentenceTransformer(name)
    dimension = model.get_sentence_embedding_dimension()
    if dimension != EMBED_DIM:
        raise RuntimeError(
            f"Embedding model '{name}' produces {dimension}-dimension vectors but the "
            f"chunks.embedding column is vector({EMBED_DIM}). Either use a {EMBED_DIM}-"
            f"dimension model or migrate the column and rebuild the HNSW index."
        )
    return model


def get_model() -> SentenceTransformer:
    """Module-level singleton. Loading per request costs ~2 s and eventually OOMs."""
    global _model
    if _model is None:
        with _lock:
            if _model is None:
                _model = load_model()
    return _model


def reset_model() -> None:
    """Test hook — drops the singleton so the next call reloads."""
    global _model
    _model = None


def embed_texts(texts: list[str]) -> list[list[float]]:
    """Batch-embed. Normalised, so cosine distance and inner product agree and
    `vector_cosine_ops` behaves predictably."""
    if not texts:
        return []
    vectors = get_model().encode(texts, batch_size=BATCH_SIZE, normalize_embeddings=True,
                                 show_progress_bar=False)
    return [[float(x) for x in vector] for vector in vectors]


def embed_query(text: str) -> list[float]:
    """The query goes through the same model with the same normalisation as the chunks.
    Using a different model or skipping normalisation on one side leaves retrieval
    working but quietly bad, which is the hardest kind of bug to notice."""
    return embed_texts([text])[0]
