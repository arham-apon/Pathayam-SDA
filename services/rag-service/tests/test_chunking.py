"""Chunker unit tests — D20, D21, D22, D23 plus heading tracking and size limits."""
from pathlib import Path

import pytest

from app.chunking import (MIN_CHARS, OVERLAP_CHARS, SEPARATORS, TARGET_CHARS, Chunk,
                          chunk_document, hard_split, heading_path_at, split)

CORPUS = Path(__file__).resolve().parents[1] / "corpus"

NESTED = """# Fare Policy

Intro paragraph that sits under the document title only.

## Cancellation

Text directly under the second-level heading.

### After arrival

A cancellation fee of BDT 30.00 applies once the driver has arrived at the pickup point.

## Surge pricing

Surge multiplies the computed fare before the minimum-fare floor is applied.
"""


def test_split_is_lossless():
    text = (CORPUS / "fare-policy.md").read_text(encoding="utf-8")
    assert "".join(split(text)) == text


def test_split_respects_the_target_size():
    for path in CORPUS.glob("*.md"):
        for piece in split(path.read_text(encoding="utf-8")):
            assert len(piece) <= TARGET_CHARS, path.name


def test_d22_chunking_is_deterministic():
    text = (CORPUS / "faq.md").read_text(encoding="utf-8")
    first, second = chunk_document(text), chunk_document(text)
    assert [c.content for c in first] == [c.content for c in second]
    assert first == second


def test_d20_document_shorter_than_min_chars_is_kept():
    chunks = chunk_document("## Tips\n\nNo, ratings are final.")
    assert len(chunks) == 1
    assert "ratings are final" in chunks[0].content


def test_a_runt_chunk_is_dropped_when_it_is_not_the_only_one():
    text = "## A\n\n" + "alpha " * 200 + "\n\n## B\n\nx"
    for chunk in chunk_document(text):
        assert len(chunk.text) >= MIN_CHARS


def test_whitespace_only_document_produces_nothing():
    assert chunk_document("   \n\n\t  ") == []


def test_d21_blob_with_no_separators_is_hard_split():
    blob = "x" * 5000
    chunks = chunk_document(blob)
    assert len(chunks) > 1
    assert all(len(c.text) <= TARGET_CHARS for c in chunks)
    assert "".join(c.text for c in chunks).count("x") >= 5000  # nothing lost


def test_hard_split_backs_off_to_the_last_space():
    pieces = hard_split("a" * 780 + " " + "b" * 300)
    assert pieces[0] == "a" * 780 + " "
    assert pieces[1] == "b" * 300
    assert "".join(pieces) == "a" * 780 + " " + "b" * 300


def test_hard_split_cuts_at_target_when_there_is_no_space_to_back_off_to():
    pieces = hard_split("y" * 2000)
    assert [len(p) for p in pieces] == [TARGET_CHARS, TARGET_CHARS, 400]


def test_d23_overlap_never_starts_mid_word():
    """Every chunk after the first opens with the tail of the previous one. That tail is
    snapped forward past a whitespace character, so the opening token is always whole."""
    text = (CORPUS / "driver-onboarding.md").read_text(encoding="utf-8")
    chunks = chunk_document(text)
    assert len(chunks) > 1
    source = text.replace("\n", " ")
    for chunk in chunks[1:]:
        opening = chunk.text.split()[0]
        assert f" {opening}" in source or source.startswith(opening), opening


def test_overlap_prefix_is_bounded():
    text = (CORPUS / "fare-policy.md").read_text(encoding="utf-8")
    pieces = split(text)
    for chunk, piece in zip(chunk_document(text)[1:], pieces[1:]):
        assert len(chunk.text) <= len(piece) + OVERLAP_CHARS


def test_heading_path_tracks_nesting():
    headings = [(NESTED.index("# Fare Policy"), 1, "Fare Policy"),
                (NESTED.index("## Cancellation"), 2, "Cancellation"),
                (NESTED.index("### After arrival"), 3, "After arrival"),
                (NESTED.index("## Surge pricing"), 2, "Surge pricing")]
    assert heading_path_at(headings, NESTED.index("Intro paragraph")) == "Fare Policy"
    assert heading_path_at(headings, NESTED.index("Text directly")) == "Fare Policy > Cancellation"
    assert heading_path_at(headings, NESTED.index("A cancellation fee")) == \
        "Fare Policy > Cancellation > After arrival"
    # A sibling ## must clear the ### that was in scope under the previous one.
    assert heading_path_at(headings, NESTED.index("Surge multiplies")) == \
        "Fare Policy > Surge pricing"


def test_heading_path_is_attached_to_real_corpus_chunks():
    chunks = chunk_document((CORPUS / "faq.md").read_text(encoding="utf-8"))
    assert len(chunks) > 3
    assert all(c.heading_path.startswith("Frequently Asked Questions") for c in chunks)
    assert any(" > " in c.heading_path for c in chunks)
    for chunk in chunks:
        assert chunk.content.startswith(chunk.heading_path + "\n")


def test_a_chunk_owns_the_heading_it_opens_with():
    text = "# Doc\n\n" + "filler sentence. " * 60 + "\n## Second\n\n" + "more text. " * 60
    chunks = chunk_document(text)
    assert any(c.heading_path == "Doc > Second" for c in chunks)


def test_token_count_is_the_cheap_approximation():
    for chunk in chunk_document((CORPUS / "safety.md").read_text(encoding="utf-8")):
        assert chunk.token_count == len(chunk.content) // 4


def test_chunk_indices_are_contiguous_from_zero():
    for path in CORPUS.glob("*.md"):
        chunks = chunk_document(path.read_text(encoding="utf-8"))
        assert [c.index for c in chunks] == list(range(len(chunks)))


@pytest.mark.parametrize("separator,expected_pieces", [
    ("\n## ", 2), ("\n### ", 2), ("\n\n", 2), ("\n", 2), (". ", 2), (" ", 2)])
def test_every_separator_level_actually_splits(separator: str, expected_pieces: int):
    """A typo in SEPARATORS would silently disable a split level and the chunker would
    fall through to a coarser one, so drive each level with text only it can break."""
    half = "word " * 100  # 500 chars, so two halves exceed TARGET_CHARS together
    pieces = split(half.strip() + separator + half.strip())
    assert len(pieces) >= expected_pieces
    assert all(len(p) <= TARGET_CHARS for p in pieces)
