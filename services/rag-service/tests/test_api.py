"""API tests — D8, D9, D30, D31, D32, D33, D35 plus the endpoint contracts.

These run against the real Postgres (so ownership and retrieval are the real ones) with
the Anthropic SDK mocked. No test here ever calls the model.
"""
import json
import uuid

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import func, select

from app import main
from app.config import get_settings
from app.db import Conversation, Message
from app.generation import Assistant
from app.ingest import ingest_corpus
from app.main import app, db_session, get_assistant
from tests.conftest import RIDER_A, RIDER_B
from tests.test_generation import fake_client, response, text_block, tool_block

pytestmark = pytest.mark.integration

ANSWER = "The cancellation fee is BDT 30.00, charged only after the driver arrives [1]."
ADMIN_ID = "99999999-9999-4999-8999-999999999999"


def as_(user_id, roles="RIDER") -> dict[str, str]:
    return {"X-User-Id": str(user_id), "X-User-Roles": roles}


@pytest.fixture
def stub_assistant():
    """Mutable holder so a test can swap in a different canned model response."""
    return {"assistant": Assistant(client=fake_client(response([text_block(ANSWER)])))}


@pytest.fixture
def client(session, stub_assistant, monkeypatch):
    monkeypatch.setenv("PATHAYAM_SECURITY_MODE", "dev")
    get_settings.cache_clear()
    main.limiter.reset()
    app.dependency_overrides[db_session] = lambda: session
    app.dependency_overrides[get_assistant] = lambda: stub_assistant["assistant"]
    # No `with` — the lifespan would load the model and demand an API key, neither of
    # which these tests need. D33 covers the lifespan separately.
    yield TestClient(app)
    app.dependency_overrides.clear()
    get_settings.cache_clear()


@pytest.fixture
def ingested(session):
    ingest_corpus(session)
    return session


def envelope_keys(body: dict) -> set[str]:
    return set(body)


# --------------------------------------------------------------------------- validation

def test_d8_a_whitespace_only_message_is_rejected(client):
    result = client.post("/assistant/chat", headers=as_(RIDER_A), json={"message": "   \n\t "})
    assert result.status_code == 400
    body = result.json()
    assert envelope_keys(body) == {"timestamp", "status", "error", "message", "path", "correlationId"}
    assert body["error"] == "VALIDATION_ERROR"
    assert body["path"] == "/assistant/chat"


def test_an_empty_message_is_rejected(client):
    assert client.post("/assistant/chat", headers=as_(RIDER_A), json={"message": ""}).status_code == 400


def test_d9_a_message_over_two_thousand_characters_is_rejected(client):
    result = client.post("/assistant/chat", headers=as_(RIDER_A), json={"message": "a" * 2001})
    assert result.status_code == 400
    assert "2000" in result.json()["message"]


def test_exactly_two_thousand_characters_is_accepted(client, ingested):
    assert client.post("/assistant/chat", headers=as_(RIDER_A),
                       json={"message": "a" * 2000}).status_code == 200


def test_the_default_422_body_is_overridden_with_the_contract_envelope(client):
    """FastAPI's default {"detail": [...]} is a different shape from every Java service,
    and the frontend has one error handler."""
    result = client.post("/assistant/chat", headers=as_(RIDER_A), json={})
    assert result.status_code == 400
    assert "detail" not in result.json()
    assert envelope_keys(result.json()) == {"timestamp", "status", "error", "message", "path", "correlationId"}


def test_a_missing_identity_header_is_401(client):
    result = client.post("/assistant/chat", json={"message": "hello"})
    assert result.status_code == 401
    assert result.json()["error"] == "UNAUTHORIZED"


def test_a_malformed_identity_header_is_401(client):
    result = client.post("/assistant/chat", headers=as_("not-a-uuid"), json={"message": "hi"})
    assert result.status_code == 401


# --------------------------------------------------------------------------- chat

def test_chat_returns_the_contract_response_shape(client, ingested, session):
    body = client.post("/assistant/chat", headers=as_(RIDER_A),
                       json={"message": "what is the cancellation fee?"}).json()
    assert set(body) == {"conversationId", "messageId", "answer", "citations", "toolCalls",
                         "usage", "stopReason"}
    assert body["answer"] == ANSWER
    assert body["stopReason"] == "end_turn"
    assert set(body["usage"]) == {"inputTokens", "outputTokens", "cacheReadInputTokens", "latencyMs"}
    citation = body["citations"][0]
    assert set(citation) >= {"index", "title", "headingPath", "source", "snippet",
                             "vectorRank", "keywordRank", "fusedScore"}
    assert citation["source"].startswith("corpus/")


def test_chat_persists_both_turns(client, ingested, session):
    body = client.post("/assistant/chat", headers=as_(RIDER_A),
                       json={"message": "what is the cancellation fee?"}).json()
    rows = session.scalars(select(Message).order_by(Message.created_at, Message.id)).all()
    assert [r.role for r in rows] == ["user", "assistant"]
    assert rows[1].citations and rows[1].stop_reason == "end_turn"
    assert str(rows[1].id) == body["messageId"]


def test_a_second_turn_continues_the_same_conversation(client, ingested, session):
    first = client.post("/assistant/chat", headers=as_(RIDER_A),
                        json={"message": "what is the cancellation fee?"}).json()
    second = client.post("/assistant/chat", headers=as_(RIDER_A),
                         json={"message": "and for a bike?",
                               "conversationId": first["conversationId"]}).json()
    assert second["conversationId"] == first["conversationId"]
    assert session.scalar(select(func.count()).select_from(Conversation)) == 1
    assert session.scalar(select(func.count()).select_from(Message)) == 4


def test_d7_an_empty_index_still_answers_with_http_200(client, session):
    """No ingest has run. The generator must be told there is no context rather than
    the endpoint failing."""
    result = client.post("/assistant/chat", headers=as_(RIDER_A), json={"message": "what is the fee?"})
    assert result.status_code == 200
    assert result.json()["citations"] == []


def test_d31_a_conversation_belonging_to_another_user_is_404(client, ingested, session):
    """404, not 403 — a 403 would confirm the conversation exists."""
    mine = client.post("/assistant/chat", headers=as_(RIDER_A),
                       json={"message": "hello"}).json()["conversationId"]
    assert client.get(f"/assistant/conversations/{mine}", headers=as_(RIDER_B)).status_code == 404
    assert client.delete(f"/assistant/conversations/{mine}", headers=as_(RIDER_B)).status_code == 404
    assert client.post("/assistant/chat", headers=as_(RIDER_B),
                       json={"message": "hi", "conversationId": mine}).status_code == 404


def test_d30_the_twenty_first_request_in_a_minute_is_rate_limited(client, ingested):
    for _ in range(20):
        assert client.post("/assistant/chat", headers=as_(RIDER_A),
                           json={"message": "fee?"}).status_code == 200
    limited = client.post("/assistant/chat", headers=as_(RIDER_A), json={"message": "fee?"})
    assert limited.status_code == 429
    assert limited.json()["error"] == "RATE_LIMITED"
    # The limit is per user, so another rider is unaffected.
    assert client.post("/assistant/chat", headers=as_(RIDER_B),
                       json={"message": "fee?"}).status_code == 200


def test_a_tool_call_is_reported_in_the_response(client, ingested, stub_assistant):
    import httpx
    import mock_backend
    from app.tools import BackendClient
    stub_assistant["assistant"] = Assistant(
        client=fake_client(response([tool_block("lookup_my_trips", {"limit": 2})], stop_reason="tool_use"),
                           response([text_block("Your last trip cost BDT 240.80 [1].")])),
        backend=BackendClient(base_url="http://backend",
                              transport=httpx.ASGITransport(app=mock_backend.app)))
    body = client.post("/assistant/chat", headers=as_(mock_backend.R1),
                       json={"message": "what did my last trip cost?"}).json()
    assert body["toolCalls"][0]["name"] == "lookup_my_trips"
    assert body["toolCalls"][0]["ok"] is True


# --------------------------------------------------------------------------- conversations

def test_conversations_are_listed_per_owner(client, ingested):
    client.post("/assistant/chat", headers=as_(RIDER_A), json={"message": "first"})
    client.post("/assistant/chat", headers=as_(RIDER_A), json={"message": "second"})
    client.post("/assistant/chat", headers=as_(RIDER_B), json={"message": "theirs"})

    mine = client.get("/assistant/conversations", headers=as_(RIDER_A)).json()
    assert mine["totalElements"] == 2
    assert {c["title"] for c in mine["content"]} == {"first", "second"}
    assert client.get("/assistant/conversations", headers=as_(RIDER_B)).json()["totalElements"] == 1


def test_a_conversation_returns_its_messages_oldest_first(client, ingested):
    conversation_id = client.post("/assistant/chat", headers=as_(RIDER_A),
                                  json={"message": "what is the fee?"}).json()["conversationId"]
    body = client.get(f"/assistant/conversations/{conversation_id}", headers=as_(RIDER_A)).json()
    assert [m["role"] for m in body["messages"]] == ["user", "assistant"]
    assert body["messages"][1]["citations"]


def test_deleting_a_conversation_removes_its_messages(client, ingested, session):
    conversation_id = client.post("/assistant/chat", headers=as_(RIDER_A),
                                  json={"message": "hello"}).json()["conversationId"]
    assert client.delete(f"/assistant/conversations/{conversation_id}",
                         headers=as_(RIDER_A)).status_code == 204
    assert session.scalar(select(func.count()).select_from(Message)) == 0


# --------------------------------------------------------------------------- search

def test_search_exposes_both_ranked_lists_and_the_fused_score(client, ingested):
    body = client.post("/assistant/search", headers=as_(RIDER_A),
                       json={"query": "cancellation fee after the driver arrives"}).json()
    assert body["vectorResults"] and body["keywordResults"] and body["fused"]
    assert all("rank" in row and "similarity" in row for row in body["vectorResults"])
    assert all("rank" in row and "tsRank" in row for row in body["keywordResults"])
    top = body["fused"][0]
    assert top["fusedScore"] > 0
    assert top["vectorRank"] is not None or top["keywordRank"] is not None


def test_search_is_scoped_to_the_caller(client, ingested, session):
    from tests.test_retrieval_integration import seed_personal_document
    seed_personal_document(session, RIDER_A,
                           "# Trip\n\n## Record\n\nYour trip to the Banani clinic cost BDT 9412.75.")
    body = client.post("/assistant/search", headers=as_(RIDER_B),
                       json={"query": "Banani clinic trip fare"}).json()
    assert "9412.75" not in json.dumps(body)


# --------------------------------------------------------------------------- streaming

def parse_sse(raw: str) -> list[tuple[str, dict]]:
    events = []
    for frame in raw.strip().split("\n\n"):
        lines = frame.splitlines()
        if len(lines) >= 2 and lines[0].startswith("event: "):
            events.append((lines[0][7:], json.loads(lines[1][6:])))
    return events


def test_streaming_sends_retrieval_before_the_first_token(client, ingested):
    with client.stream("POST", "/assistant/chat/stream", headers=as_(RIDER_A),
                       json={"message": "what is the cancellation fee?"}) as result:
        assert result.status_code == 200
        assert result.headers["content-type"].startswith("text/event-stream")
        assert result.headers["cache-control"] == "no-cache"
        assert result.headers["x-accel-buffering"] == "no"
        events = parse_sse(result.read().decode())

    kinds = [name for name, _ in events]
    assert kinds[0] == "start" and kinds[1] == "retrieval"
    assert kinds.index("retrieval") < kinds.index("token")
    assert kinds[-1] == "done"
    assert events[1][1]["citations"][0]["source"].startswith("corpus/")
    assert events[-1][1]["stopReason"] == "end_turn"


def test_streaming_persists_the_answer_when_the_stream_completes(client, ingested, session):
    with client.stream("POST", "/assistant/chat/stream", headers=as_(RIDER_A),
                       json={"message": "what is the cancellation fee?"}) as result:
        result.read()
    rows = session.scalars(select(Message).order_by(Message.created_at, Message.id)).all()
    assert [r.role for r in rows] == ["user", "assistant"]
    assert rows[1].content.strip() == ANSWER


def test_d32_closing_the_stream_early_cleans_up_and_leaves_the_service_usable(client, ingested):
    """A disconnect must not wedge the generator or leak an Anthropic stream."""
    with client.stream("POST", "/assistant/chat/stream", headers=as_(RIDER_A),
                       json={"message": "what is the cancellation fee?"}) as result:
        for _ in result.iter_lines():
            break  # walk away after the first frame
    assert client.post("/assistant/chat", headers=as_(RIDER_A),
                       json={"message": "still working?"}).status_code == 200


def test_streaming_emits_an_error_event_when_generation_fails(client, ingested, stub_assistant):
    class Exploding:
        class messages:
            @staticmethod
            def stream(**kwargs):
                raise RuntimeError("upstream is down")

    stub_assistant["assistant"] = Assistant(client=Exploding())
    with client.stream("POST", "/assistant/chat/stream", headers=as_(RIDER_A),
                       json={"message": "hello"}) as result:
        events = parse_sse(result.read().decode())
    assert events[-1][0] == "error"
    assert events[-1][1]["error"] == "UPSTREAM_UNAVAILABLE"


# --------------------------------------------------------------------------- admin & health

def test_admin_endpoints_reject_a_non_admin(client):
    assert client.post("/assistant/admin/ingest", headers=as_(RIDER_A)).status_code == 403
    assert client.post("/assistant/admin/index-trip", headers=as_(RIDER_A),
                       json={"userId": str(RIDER_A), "trip": {}}).status_code == 403


def test_admin_ingest_runs_the_corpus(client, session):
    body = client.post("/assistant/admin/ingest", headers=as_(ADMIN_ID, "ADMIN")).json()
    assert body["status"] == "SUCCEEDED"
    assert body["documentsSeen"] == 7 and body["chunksWritten"] > 0
    assert client.post("/assistant/admin/ingest",
                       headers=as_(ADMIN_ID, "ADMIN")).json()["documentsChanged"] == 0


def test_admin_index_trip_writes_a_personal_document(client, session):
    body = client.post("/assistant/admin/index-trip", headers=as_(ADMIN_ID, "ADMIN"), json={
        "userId": str(RIDER_A),
        "trip": {"tripId": "aaaaaaaa-0000-4000-8000-000000000001", "status": "PAID",
                 "vehicleType": "CAR", "pickupAddress": "Gulshan 2 Circle",
                 "dropoffAddress": "Banani 11", "distanceKm": 6.4, "durationMinutes": 22,
                 "fare": "234.80", "completedAt": "2026-08-01T10:00:00.000Z"}}).json()
    assert body["chunksWritten"] >= 1


def test_d35_health_before_ingest_reports_zero_chunks(client, session):
    body = client.get("/health").json()
    assert body == {"status": "UP", "model": "all-MiniLM-L6-v2", "dim": 384, "chunks": 0}


def test_health_counts_chunks_after_ingest(client, ingested):
    assert client.get("/health").json()["chunks"] > 0


def test_d33_startup_fails_loudly_when_the_api_key_is_missing(monkeypatch):
    """Better here, with a message that names the problem, than as a 500 on the first
    chat request that reads like an SDK bug. Both providers have to be cleared — a
    GROQ_API_KEY in the developer's environment is a working configuration."""
    monkeypatch.setenv("ANTHROPIC_API_KEY", "")
    monkeypatch.setenv("GROQ_API_KEY", "")
    get_settings.cache_clear()
    try:
        with pytest.raises(RuntimeError, match="ANTHROPIC_API_KEY"):
            with TestClient(app):
                pass
    finally:
        get_settings.cache_clear()


def test_get_assistant_is_503_before_the_lifespan_has_run(client):
    """Reachable in practice: a request arriving while the model is still loading."""
    app.dependency_overrides.pop(get_assistant)
    try:
        result = client.post("/assistant/chat", headers=as_(RIDER_A), json={"message": "hi"})
        assert result.status_code == 503
        assert result.json()["error"] == "UPSTREAM_UNAVAILABLE"
    finally:
        app.dependency_overrides[get_assistant] = lambda: None


def test_a_generation_failure_is_503_not_500(client, ingested, stub_assistant):
    """500 INTERNAL_ERROR reads like a bug in this service. The provider being down is
    an upstream failure, and the streaming route already says so."""
    class Exploding(Assistant):
        async def answer(self, *args, **kwargs):
            raise RuntimeError("the model provider is down")

    stub_assistant["assistant"] = Exploding(client=object())
    result = client.post("/assistant/chat", headers=as_(RIDER_A), json={"message": "hello"})
    assert result.status_code == 503
    assert result.json()["error"] == "UPSTREAM_UNAVAILABLE"
    assert "the model provider is down" not in result.text


def test_a_failed_generation_writes_no_half_turn(client, ingested, session, stub_assistant):
    class Exploding(Assistant):
        async def answer(self, *args, **kwargs):
            raise RuntimeError("down")

    stub_assistant["assistant"] = Exploding(client=object())
    client.post("/assistant/chat", headers=as_(RIDER_A), json={"message": "hello"})
    assert session.scalar(select(func.count()).select_from(Message)) == 0


def test_health_reports_down_when_the_database_is_unreachable(client, monkeypatch):
    def explode():
        raise RuntimeError("could not connect to server")

    monkeypatch.setattr(main, "get_session_factory", explode)
    result = client.get("/health")
    assert result.status_code == 503
    assert result.json()["status"] == "DOWN"
    assert result.json()["dim"] == 384


def test_d33_startup_accepts_a_groq_key_when_anthropic_is_absent(monkeypatch):
    """The fallback provider is a working configuration, not a missing one."""
    monkeypatch.setenv("ANTHROPIC_API_KEY", "")
    monkeypatch.setenv("GROQ_API_KEY", "gsk-test")
    monkeypatch.setattr(main, "get_model", lambda: None)
    monkeypatch.setattr(main, "ensure_schema", lambda: False)
    get_settings.cache_clear()
    try:
        with TestClient(app):
            pass
    finally:
        get_settings.cache_clear()
