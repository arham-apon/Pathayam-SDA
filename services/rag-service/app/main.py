"""FastAPI application — the /assistant endpoints.

Base path /assistant. Every endpoint is scoped to the authenticated caller: retrieval
filters on the caller's user id, tools run with the caller's own token, and a
conversation that belongs to somebody else is a 404, never a 403 — a 403 would confirm
that the conversation exists.
"""
from __future__ import annotations

import json
import logging
import uuid
from collections.abc import AsyncIterator, Iterator
from contextlib import asynccontextmanager
from datetime import datetime, timedelta, timezone
from typing import Any

import anyio
from fastapi import Depends, FastAPI, Query, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse, StreamingResponse
from pydantic import BaseModel, Field, field_validator
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.auth import Principal, current_principal, require_admin
from app.config import get_settings
from app.db import Chunk, Conversation, Message, ensure_schema, get_session_factory
from app.embeddings import EMBED_DIM, MODEL_NAME, embed_query, get_model
from app.errors import ApiError, install_error_handlers
from app.generation import Assistant, build_citations
from app.ingest import index_trip, ingest_corpus
from app.llm import missing_key_message
from app.ratelimit import RateLimiter
from app.retrieval import fuse, keyword_search, retrieve, vector_search
from app.tools import BackendClient

MAX_MESSAGE_CHARS = 2000
HISTORY_MESSAGES = 6

limiter = RateLimiter(get_settings().rag_rate_limit_per_minute)


@asynccontextmanager
async def lifespan(app: FastAPI) -> AsyncIterator[None]:
    settings = get_settings()
    if not (settings.anthropic_api_key or settings.groq_api_key):
        # Fail here with a message that names the problem, rather than as a 500 on the
        # first chat request that reads like an SDK bug.
        raise RuntimeError(missing_key_message())
    get_model()  # loads the singleton and asserts the 384-dimension contract
    # The container starts against an empty database on a fresh volume, and nothing else
    # runs the DDL. Applying it here keeps `docker compose up` a single step; it is a
    # no-op once the schema exists.
    if ensure_schema():
        logging.getLogger("uvicorn.error").info("Applied migrations/001_rag_init.sql")
    app.state.assistant = Assistant(backend=BackendClient())
    yield


app = FastAPI(title="Pathayam RAG assistant", version="1.0.0", lifespan=lifespan)
app.add_middleware(CORSMiddleware, allow_origins=["http://localhost:3000"],
                   allow_credentials=True, allow_methods=["*"], allow_headers=["*"])
install_error_handlers(app)


# --------------------------------------------------------------------------- schemas

class ChatRequest(BaseModel):
    message: str = Field(..., description="1 to 2000 characters")
    conversationId: uuid.UUID | None = None

    @field_validator("message")
    @classmethod
    def message_must_have_content(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("message must not be empty")
        if len(value) > MAX_MESSAGE_CHARS:
            raise ValueError(f"message must be at most {MAX_MESSAGE_CHARS} characters")
        return value


class SearchRequest(BaseModel):
    query: str = Field(..., min_length=1)
    topK: int = Field(default=6, ge=1, le=20)


class IndexTripRequest(BaseModel):
    userId: uuid.UUID
    trip: dict[str, Any]


# --------------------------------------------------------------------------- dependencies

def db_session() -> Iterator[Session]:
    with get_session_factory()() as session:
        yield session


def get_assistant(request: Request) -> Assistant:
    assistant = getattr(request.app.state, "assistant", None)
    if assistant is None:  # pragma: no cover - only if lifespan did not run
        raise ApiError(503, "The assistant is not ready yet")
    return assistant


def rate_limited(principal: Principal) -> None:
    if not limiter.allow(principal.user_id):
        raise ApiError(429, "Too many assistant requests. Try again in a minute.", "RATE_LIMITED")


# --------------------------------------------------------------------------- helpers

def _iso(moment: datetime) -> str:
    return moment.astimezone(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def owned_conversation(session: Session, conversation_id: uuid.UUID, principal: Principal) -> Conversation:
    conversation = session.get(Conversation, conversation_id)
    if conversation is None or str(conversation.user_id) != principal.user_id:
        raise ApiError(404, "Conversation not found")
    return conversation


def load_history(session: Session, conversation: Conversation) -> list[dict[str, str]]:
    rows = session.scalars(
        select(Message).where(Message.conversation_id == conversation.id)
        .order_by(Message.created_at.desc(), Message.id).limit(HISTORY_MESSAGES)).all()
    return [{"role": row.role, "content": row.content} for row in reversed(rows)]


async def retrieve_hits(session: Session, question: str, caller_id: str, top_k: int = 6):
    """Embedding and SQL are both blocking; run them off the event loop so one chat
    request cannot stall every open SSE stream."""
    def work():
        return retrieve(session, question, embed_query(question), caller_id, top_k=top_k)
    return await anyio.to_thread.run_sync(work)


def start_conversation(session: Session, principal: Principal, conversation_id: uuid.UUID | None,
                       first_message: str) -> Conversation:
    if conversation_id is not None:
        return owned_conversation(session, conversation_id, principal)
    conversation = Conversation(id=uuid.uuid4(), user_id=uuid.UUID(principal.user_id),
                                title=first_message[:160])
    session.add(conversation)
    session.commit()
    return conversation


def turn_timestamps() -> tuple[datetime, datetime]:
    """The `created_at` default is `now()`, which is the *transaction* timestamp — both
    rows of a turn would get the same value and the conversation would render in random
    id order. Stamp them explicitly so the assistant turn sorts after the user turn."""
    now = datetime.now(timezone.utc)
    return now, now + timedelta(milliseconds=1)


def record_turn(session: Session, conversation: Conversation, question: str, answer: str,
                citations: list[dict[str, Any]], tool_calls: list[dict[str, Any]],
                usage: dict[str, Any], stop_reason: str) -> uuid.UUID:
    asked_at, answered_at = turn_timestamps()
    session.add(Message(id=uuid.uuid4(), conversation_id=conversation.id, role="user",
                        content=question, created_at=asked_at))
    message_id = uuid.uuid4()
    session.add(Message(id=message_id, conversation_id=conversation.id, role="assistant",
                        content=answer, citations=citations, tool_calls=tool_calls,
                        input_tokens=usage.get("inputTokens"), output_tokens=usage.get("outputTokens"),
                        latency_ms=usage.get("latencyMs"), stop_reason=stop_reason[:24],
                        created_at=answered_at))
    conversation.updated_at = answered_at
    session.commit()
    return message_id


# --------------------------------------------------------------------------- endpoints

@app.post("/assistant/chat")
async def chat(body: ChatRequest, principal: Principal = Depends(current_principal),
               session: Session = Depends(db_session),
               assistant: Assistant = Depends(get_assistant)) -> dict[str, Any]:
    rate_limited(principal)
    conversation = start_conversation(session, principal, body.conversationId, body.message)
    history = load_history(session, conversation)
    hits = await retrieve_hits(session, body.message, principal.user_id)

    try:
        result = await assistant.answer(body.message, hits, history, principal)
    except Exception:
        # The streaming route already reports this as an `error` frame; without this the
        # non-streaming one returns 500 INTERNAL_ERROR, which reads like a bug in this
        # service rather than the model provider being down.
        logging.getLogger("uvicorn.error").exception("Generation failed")
        raise ApiError(503, "The assistant is temporarily unavailable") from None
    usage = {"inputTokens": result.input_tokens, "outputTokens": result.output_tokens,
             "cacheReadInputTokens": result.cache_read_input_tokens, "latencyMs": result.latency_ms}
    tool_calls = [{"name": r.name, "durationMs": r.duration_ms, "ok": r.ok} for r in result.tool_calls]
    message_id = record_turn(session, conversation, body.message, result.answer,
                             result.citations, tool_calls, usage, result.stop_reason)

    return {"conversationId": str(conversation.id), "messageId": str(message_id),
            "answer": result.answer, "citations": result.citations, "toolCalls": tool_calls,
            "usage": usage, "stopReason": result.stop_reason}


def sse(event: str, data: dict[str, Any]) -> bytes:
    return f"event: {event}\ndata: {json.dumps(data)}\n\n".encode()


@app.post("/assistant/chat/stream")
async def chat_stream(body: ChatRequest, principal: Principal = Depends(current_principal),
                      session: Session = Depends(db_session),
                      assistant: Assistant = Depends(get_assistant)) -> StreamingResponse:
    rate_limited(principal)
    conversation = start_conversation(session, principal, body.conversationId, body.message)
    history = load_history(session, conversation)
    hits = await retrieve_hits(session, body.message, principal.user_id)
    citations = build_citations(hits)
    message_id = uuid.uuid4()

    async def frames() -> AsyncIterator[bytes]:
        answer, stop_reason, usage, tool_calls = "", "error", {}, []
        try:
            yield sse("start", {"conversationId": str(conversation.id), "messageId": str(message_id)})
            # Citations before the first token, so the UI can render chips while the
            # answer types out.
            yield sse("retrieval", {"citations": citations})
            async for event, data in assistant.stream(body.message, hits, history, principal):
                if event == "done":
                    answer, stop_reason = data.pop("answer", ""), data["stopReason"]
                    usage, tool_calls = data["usage"], data["toolCalls"]
                yield sse(event, data)
        except Exception:
            # Logged, not just reported: the client gets one opaque frame, and without
            # this the cause of a failed stream is nowhere at all.
            logging.getLogger("uvicorn.error").exception("Streaming generation failed")
            yield sse("error", {"error": "UPSTREAM_UNAVAILABLE",
                                "message": "The assistant is temporarily unavailable"})
        finally:
            # Runs on a client disconnect too, so a half-finished answer is still stored
            # and the Anthropic stream is closed by its context manager.
            if answer:
                asked_at, answered_at = turn_timestamps()
                session.add(Message(id=uuid.uuid4(), conversation_id=conversation.id, role="user",
                                    content=body.message, created_at=asked_at))
                session.add(Message(id=message_id, conversation_id=conversation.id,
                                    role="assistant", content=answer, citations=citations,
                                    tool_calls=tool_calls,
                                    input_tokens=usage.get("inputTokens"),
                                    output_tokens=usage.get("outputTokens"),
                                    latency_ms=usage.get("latencyMs"), stop_reason=stop_reason[:24],
                                    created_at=answered_at))
                conversation.updated_at = answered_at
                session.commit()

    return StreamingResponse(frames(), media_type="text/event-stream", headers={
        "Cache-Control": "no-cache", "Connection": "keep-alive",
        # Without this an intermediary buffers the whole body and "streaming" arrives
        # in one lump at the end.
        "X-Accel-Buffering": "no"})


@app.get("/assistant/conversations")
async def list_conversations(page: int = Query(0, ge=0), size: int = Query(20, ge=1, le=100),
                             principal: Principal = Depends(current_principal),
                             session: Session = Depends(db_session)) -> dict[str, Any]:
    owner = uuid.UUID(principal.user_id)
    total = session.scalar(select(func.count()).select_from(Conversation)
                           .where(Conversation.user_id == owner)) or 0
    rows = session.scalars(select(Conversation).where(Conversation.user_id == owner)
                           .order_by(Conversation.updated_at.desc())
                           .offset(page * size).limit(size)).all()
    return {"content": [{"conversationId": str(c.id), "title": c.title,
                         "createdAt": _iso(c.created_at), "updatedAt": _iso(c.updated_at)}
                        for c in rows],
            "page": page, "size": size, "totalElements": total,
            "totalPages": max(1, -(-total // size))}


@app.get("/assistant/conversations/{conversation_id}")
async def get_conversation(conversation_id: uuid.UUID,
                           principal: Principal = Depends(current_principal),
                           session: Session = Depends(db_session)) -> dict[str, Any]:
    conversation = owned_conversation(session, conversation_id, principal)
    rows = session.scalars(select(Message).where(Message.conversation_id == conversation.id)
                           .order_by(Message.created_at, Message.id)).all()
    return {"conversationId": str(conversation.id), "title": conversation.title,
            "createdAt": _iso(conversation.created_at),
            "messages": [{"messageId": str(m.id), "role": m.role, "content": m.content,
                          "citations": m.citations, "toolCalls": m.tool_calls,
                          "createdAt": _iso(m.created_at)} for m in rows]}


@app.delete("/assistant/conversations/{conversation_id}", status_code=204, response_model=None)
async def delete_conversation(conversation_id: uuid.UUID,
                              principal: Principal = Depends(current_principal),
                              session: Session = Depends(db_session)) -> None:
    session.delete(owned_conversation(session, conversation_id, principal))
    session.commit()


@app.post("/assistant/search")
async def search(body: SearchRequest, principal: Principal = Depends(current_principal),
                 session: Session = Depends(db_session)) -> dict[str, Any]:
    """Debug and demo: the raw hybrid-search result with both ranks and the fused score."""
    def work():
        query_vector = embed_query(body.query)
        vector_hits = vector_search(session, query_vector, principal.user_id)
        keyword_hits = keyword_search(session, body.query, principal.user_id)
        return vector_hits, keyword_hits, fuse(vector_hits, keyword_hits)[:body.topK]

    vector_hits, keyword_hits, fused = await anyio.to_thread.run_sync(work)
    return {
        "query": body.query,
        "vectorResults": [{"chunkId": h.chunk_id, "rank": h.vector_rank, "similarity": h.similarity,
                           "title": h.title, "headingPath": h.heading_path} for h in vector_hits],
        "keywordResults": [{"chunkId": h.chunk_id, "rank": h.keyword_rank, "tsRank": h.keyword_score,
                            "title": h.title, "headingPath": h.heading_path} for h in keyword_hits],
        "fused": [{"chunkId": h.chunk_id, "fusedScore": round(h.fused_score, 6),
                   "vectorRank": h.vector_rank, "keywordRank": h.keyword_rank,
                   "title": h.title, "headingPath": h.heading_path, "source": h.source,
                   "tokenCount": h.token_count, "content": h.content} for h in fused],
    }


@app.post("/assistant/admin/ingest")
async def admin_ingest(principal: Principal = Depends(require_admin),
                       session: Session = Depends(db_session)) -> dict[str, Any]:
    result = await anyio.to_thread.run_sync(lambda: ingest_corpus(session))
    return {"runId": result.run_id, "documentsSeen": result.documents_seen,
            "documentsChanged": result.documents_changed, "chunksWritten": result.chunks_written,
            "status": result.status, "error": result.error}


@app.post("/assistant/admin/index-trip", status_code=201)
async def admin_index_trip(body: IndexTripRequest, principal: Principal = Depends(require_admin),
                           session: Session = Depends(db_session)) -> dict[str, Any]:
    written = await anyio.to_thread.run_sync(lambda: index_trip(session, body.trip, body.userId))
    return {"tripId": body.trip.get("tripId"), "userId": str(body.userId), "chunksWritten": written}


@app.get("/health")
async def health() -> Any:
    try:
        with get_session_factory()() as session:
            chunks = session.scalar(select(func.count()).select_from(Chunk)) or 0
    except Exception as exc:
        return JSONResponse(status_code=503, content={
            "status": "DOWN", "model": MODEL_NAME.split("/")[-1], "dim": EMBED_DIM,
            "error": str(exc)[:200]})
    return {"status": "UP", "model": MODEL_NAME.split("/")[-1], "dim": EMBED_DIM, "chunks": chunks}
