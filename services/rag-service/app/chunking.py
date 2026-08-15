"""Recursive character splitter for the markdown corpus.

Written by hand rather than pulled from a library: the split points, the overlap
rule and the heading tracking are all things the retrieval quality depends on, and
a library would hide them.

The splitter is deterministic — the same input always produces byte-identical
chunks. Re-ingest relies on that: a chunker that churns rewrites the whole table
on every run and makes the content-hash short-circuit pointless.
"""
from __future__ import annotations

import re
from dataclasses import dataclass

TARGET_CHARS = 800
OVERLAP_CHARS = 120
MIN_CHARS = 40
SEPARATORS = ["\n## ", "\n### ", "\n\n", "\n", ". ", " "]

_HEADING = re.compile(r"^(#{1,3}) +(\S.*?)\s*$", re.MULTILINE)


@dataclass(frozen=True)
class Chunk:
    index: int
    content: str  # heading_path + "\n" + text — this is what gets embedded and stored
    text: str  # the raw slice of the document, without the heading prefix
    heading_path: str
    token_count: int


def split(text: str, separators: list[str] | None = None) -> list[str]:
    """Split text into pieces of at most TARGET_CHARS, preferring the coarsest
    separator that works. Concatenating the result reproduces the input exactly."""
    separators = SEPARATORS if separators is None else separators
    if len(text) <= TARGET_CHARS:
        return [text]
    for position, sep in enumerate(separators):
        if sep not in text:
            continue
        parts, buf, out = text.split(sep), "", []
        for i, part in enumerate(parts):
            piece = part if i == 0 else sep + part
            if len(buf) + len(piece) <= TARGET_CHARS:
                buf += piece
                continue
            if buf:
                out.append(buf)
            if len(piece) <= TARGET_CHARS:
                buf = piece
            else:  # a single piece is over budget on its own — go one separator finer
                out.extend(split(piece, separators[position + 1:]))
                buf = ""
        if buf:
            out.append(buf)
        return out
    return hard_split(text)


def hard_split(text: str) -> list[str]:
    """Last resort: no separator survives, so cut on length. Back off to the last
    space in the final MIN_CHARS so a chunk never ends mid-word."""
    out, start = [], 0
    while start < len(text):
        end = min(start + TARGET_CHARS, len(text))
        if end < len(text):
            floor = max(start + 1, end - MIN_CHARS)
            boundary = text.rfind(" ", floor, end)
            if boundary != -1:
                end = boundary + 1
        out.append(text[start:end])
        start = end
    return out


def heading_path_at(headings: list[tuple[int, int, str]], offset: int) -> str:
    """The `#`/`##`/`###` headings in scope at a character offset, joined with ' > '."""
    scope: dict[int, str] = {}
    for start, level, title in headings:
        if start > offset:
            break
        scope = {lvl: t for lvl, t in scope.items() if lvl < level}
        scope[level] = title
    return " > ".join(scope[level] for level in sorted(scope))


def _overlap_prefix(previous: str) -> str:
    """The tail of the previous chunk, snapped *forward* to the next word boundary
    so the next chunk never opens on half a word."""
    if len(previous) <= OVERLAP_CHARS:
        return previous
    tail = previous[-OVERLAP_CHARS:]
    boundary = re.search(r"\s", tail)
    return tail[boundary.end():] if boundary else ""


def chunk_document(text: str) -> list[Chunk]:
    """Split a document, attach heading paths, apply overlap, drop the runts."""
    if not text.strip():
        return []
    headings = [(m.start(), len(m.group(1)), m.group(2)) for m in _HEADING.finditer(text)]

    pieces, offsets, cursor = split(text), [], 0
    for piece in pieces:
        # A chunk that opens with its own heading owns that heading, so measure the
        # scope from the first non-blank character rather than from the raw offset.
        offsets.append(cursor + (len(piece) - len(piece.lstrip())))
        cursor += len(piece)

    chunks: list[Chunk] = []
    for i, (piece, offset) in enumerate(zip(pieces, offsets)):
        body = (_overlap_prefix(pieces[i - 1]) + piece) if i else piece
        body = body.strip()
        if not body or (len(body) < MIN_CHARS and len(pieces) > 1):
            continue
        path = heading_path_at(headings, offset)
        content = f"{path}\n{body}" if path else body
        chunks.append(Chunk(index=len(chunks), content=content, text=body,
                            heading_path=path, token_count=len(content) // 4))
    return chunks
