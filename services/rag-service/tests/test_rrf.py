"""Reciprocal rank fusion and the context budget — D26, D27, D28. No database needed."""
import math

from app.retrieval import (CONTEXT_TOKEN_BUDGET, RRF_K, Hit, apply_context_budget, fuse,
                           rrf_scores, to_vector_literal)


def hit(chunk_id: str, *, similarity=None, keyword_score=None, vector_rank=None,
        keyword_rank=None, token_count=100) -> Hit:
    return Hit(chunk_id=chunk_id, content=f"content of {chunk_id}", heading_path="A > B",
               title="Doc", source="corpus/doc.md", token_count=token_count,
               similarity=similarity, keyword_score=keyword_score,
               vector_rank=vector_rank, keyword_rank=keyword_rank)


def test_hand_computed_fused_score():
    """A chunk ranked 1 by vector search and 2 by keyword search scores
    1/(60+1) + 1/(60+2) = 0.032522. This is the number in the contract's example."""
    scores = rrf_scores([["a", "b"], ["b", "a"]])
    assert math.isclose(scores["a"], 1 / 61 + 1 / 62, rel_tol=1e-12)
    assert math.isclose(scores["a"], 0.0325216, abs_tol=1e-6)


def test_d27_a_chunk_in_only_one_list_is_still_scored():
    scores = rrf_scores([["only-vector"], ["only-keyword"]])
    assert math.isclose(scores["only-vector"], 1 / 61)
    assert math.isclose(scores["only-keyword"], 1 / 61)
    assert set(scores) == {"only-vector", "only-keyword"}


def test_appearing_in_both_lists_beats_appearing_in_one():
    scores = rrf_scores([["both", "vector-only"], ["both", "keyword-only"]])
    assert scores["both"] > scores["vector-only"]
    assert scores["both"] > scores["keyword-only"]


def test_d26_identical_fused_scores_order_by_chunk_id():
    """Two chunks at the same rank in the same position of their lists tie exactly.
    Without the chunk_id tiebreak the order would depend on dict iteration."""
    vector = [hit("zzz", similarity=0.9, vector_rank=1)]
    keyword = [hit("aaa", keyword_score=0.4, keyword_rank=1)]
    fused = fuse(vector, keyword)
    assert math.isclose(fused[0].fused_score, fused[1].fused_score)
    assert [h.chunk_id for h in fused] == ["aaa", "zzz"]
    assert [h.chunk_id for h in fuse(keyword, vector)] == ["aaa", "zzz"]


def test_fuse_keeps_both_ranks_and_both_raw_scores():
    """The /assistant/search debug endpoint shows where each result came from, so the
    merge must not lose the side that did not win."""
    merged = fuse([hit("x", similarity=0.71, vector_rank=1)],
                  [hit("other", keyword_score=0.40, keyword_rank=1),
                   hit("x", keyword_score=0.13, keyword_rank=2)])
    only = next(h for h in merged if h.chunk_id == "x")
    assert only.vector_rank == 1 and only.keyword_rank == 2
    assert only.similarity == 0.71 and only.keyword_score == 0.13
    assert math.isclose(only.fused_score, 1 / 61 + 1 / 62)


def test_fuse_sorts_by_score_descending():
    vector = [hit("top", vector_rank=1), hit("mid", vector_rank=2), hit("low", vector_rank=3)]
    keyword = [hit("mid", keyword_rank=1)]
    assert [h.chunk_id for h in fuse(vector, keyword)] == ["mid", "top", "low"]


def test_fuse_of_two_empty_lists_is_empty():
    assert fuse([], []) == []


def test_d28_context_budget_truncates_at_a_chunk_boundary():
    hits = [hit(f"c{i}", token_count=1200) for i in range(5)]
    selected = apply_context_budget(hits)
    assert [h.chunk_id for h in selected] == ["c0", "c1"]
    assert sum(h.token_count for h in selected) <= CONTEXT_TOKEN_BUDGET


def test_context_budget_keeps_everything_that_fits():
    hits = [hit(f"c{i}", token_count=200) for i in range(6)]
    assert apply_context_budget(hits) == hits


def test_context_budget_always_keeps_the_first_chunk():
    huge = hit("oversized", token_count=CONTEXT_TOKEN_BUDGET + 500)
    assert apply_context_budget([huge, hit("next")]) == [huge]


def test_rrf_k_dampens_the_gap_between_adjacent_ranks():
    """K=60 is what stops rank 1 from dominating rank 2 outright. With a small K the
    top of one list would always win regardless of the other list."""
    with_k = rrf_scores([["first", "second"]], k=RRF_K)
    without_k = rrf_scores([["first", "second"]], k=0)
    assert with_k["first"] / with_k["second"] < without_k["first"] / without_k["second"]


def test_vector_literal_format_is_pgvector_text_input():
    assert to_vector_literal([0.5, -0.25, 0.0]) == "[0.5,-0.25,0.0]"
    assert to_vector_literal([1, 2]) == "[1.0,2.0]"
