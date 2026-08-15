"""Embedding tests — D24 plus the shape and normalisation guarantees retrieval assumes.

These download all-MiniLM-L6-v2 (~90 MB) on the first run and then use the local cache.
"""
import math

import pytest

from app import embeddings
from app.embeddings import EMBED_DIM, embed_query, embed_texts, load_model


def test_d24_a_768_dimension_model_fails_to_load_with_a_clear_message(monkeypatch):
    """The failure must name the column and the dimension, not surface later as a
    psycopg insert error that reads like a driver bug."""
    class Wrong:
        def __init__(self, name): self.name = name
        def get_sentence_embedding_dimension(self): return 768

    monkeypatch.setattr(embeddings, "SentenceTransformer", Wrong)
    with pytest.raises(RuntimeError) as caught:
        load_model("some/768-dim-model")
    message = str(caught.value)
    assert "768" in message and "384" in message and "vector(384)" in message


def test_the_configured_model_matches_the_frozen_dimension():
    assert load_model().get_sentence_embedding_dimension() == EMBED_DIM


def test_embed_texts_returns_the_expected_shape():
    vectors = embed_texts(["cancellation fee", "how much is a bike ride", "driver payout"])
    assert len(vectors) == 3
    assert all(len(v) == EMBED_DIM for v in vectors)
    assert all(isinstance(x, float) for x in vectors[0])


def test_vectors_are_l2_normalised():
    for vector in embed_texts(["surge pricing in Dhaka", "80/20 earnings split"]):
        assert math.isclose(math.sqrt(sum(x * x for x in vector)), 1.0, rel_tol=1e-5)


def test_embed_query_matches_embed_texts_for_the_same_string():
    """Query and chunk must go through the same path; a divergence here is the silent
    RAG bug where retrieval still 'works' and is quietly worse."""
    assert embed_query("what is the cancellation fee") == embed_texts(["what is the cancellation fee"])[0]


def test_empty_input_is_not_a_model_call():
    assert embed_texts([]) == []


def test_semantically_close_text_scores_higher_than_unrelated_text():
    query, near, far = embed_texts([
        "how much does it cost to cancel a ride",
        "a cancellation fee of BDT 30.00 applies once the driver has arrived",
        "up to three emergency contacts can be saved in account settings"])
    dot = lambda a, b: sum(x * y for x, y in zip(a, b))
    assert dot(query, near) > dot(query, far)


def test_singleton_is_loaded_once():
    embeddings.reset_model()
    first = embeddings.get_model()
    assert embeddings.get_model() is first
