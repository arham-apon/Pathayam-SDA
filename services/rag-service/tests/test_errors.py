"""The shared error envelope.

Every failure the service can produce has to come out in the same shape, because the
frontend has exactly one error handler. The cases here are the ones that bypass the
`ApiError` path: FastAPI's own validation errors, Starlette's 404 and 405, and an
unhandled exception.
"""
import pytest
from fastapi import FastAPI
from fastapi.exceptions import RequestValidationError
from fastapi.testclient import TestClient
from pydantic import BaseModel

from app.errors import ApiError, _first_validation_message, envelope, install_error_handlers

ENVELOPE_KEYS = {"timestamp", "status", "error", "message", "path", "correlationId"}


class Body(BaseModel):
    count: int


@pytest.fixture
def client() -> TestClient:
    app = FastAPI()
    install_error_handlers(app)

    @app.post("/thing")
    async def thing(body: Body) -> dict:
        return {"count": body.count}

    @app.get("/teapot")
    async def teapot() -> dict:
        raise ApiError(409, "Already there", "CONFLICT")

    @app.get("/odd-status")
    async def odd_status() -> dict:
        raise ApiError(418, "I am a teapot")

    @app.get("/boom")
    async def boom() -> dict:
        raise RuntimeError("something the developer did not anticipate")

    # raise_server_exceptions=False so the handler runs instead of the exception
    # propagating into the test.
    return TestClient(app, raise_server_exceptions=False)


def test_the_envelope_carries_every_contract_field():
    body = envelope(404, "NOT_FOUND", "no", "/p")
    assert set(body) == ENVELOPE_KEYS
    assert body["timestamp"].endswith("Z")
    assert body["correlationId"]


def test_a_correlation_id_from_the_caller_is_echoed_back(client):
    body = client.get("/teapot", headers={"X-Correlation-Id": "trace-42"}).json()
    assert body["correlationId"] == "trace-42"


def test_an_api_error_uses_the_status_name_when_no_code_is_given(client):
    body = client.get("/odd-status").json()
    assert body["status"] == 418 and body["error"] == "ERROR"


def test_an_explicit_error_code_wins_over_the_status_name(client):
    assert client.get("/teapot").json()["error"] == "CONFLICT"


def test_a_validation_error_is_400_in_the_shared_shape_not_fastapis_detail_list(client):
    result = client.post("/thing", json={"count": "not a number"})
    assert result.status_code == 400
    assert set(result.json()) == ENVELOPE_KEYS
    assert "detail" not in result.json()
    assert result.json()["error"] == "VALIDATION_ERROR"


def test_the_validation_message_names_the_field(client):
    assert "count" in client.post("/thing", json={}).json()["message"]


def test_an_empty_validation_error_list_still_produces_a_message():
    assert _first_validation_message(RequestValidationError([])) == "Request body is invalid"


def test_the_body_prefix_is_stripped_from_the_field_path():
    error = RequestValidationError([{"loc": ("body", "count"), "msg": "field required"}])
    assert _first_validation_message(error) == "count field required"


def test_an_unknown_route_is_a_404_in_the_shared_shape(client):
    result = client.get("/nope")
    assert result.status_code == 404
    assert set(result.json()) == ENVELOPE_KEYS
    assert result.json()["error"] == "NOT_FOUND"


def test_a_wrong_method_is_a_405_in_the_shared_shape(client):
    result = client.get("/thing")
    assert result.status_code == 405
    assert set(result.json()) == ENVELOPE_KEYS
    assert result.json()["error"] == "ERROR"


def test_an_unhandled_exception_is_a_500_that_leaks_nothing(client):
    result = client.get("/boom")
    assert result.status_code == 500
    assert set(result.json()) == ENVELOPE_KEYS
    assert result.json()["message"] == "An unexpected error occurred"
    assert "something the developer did not anticipate" not in result.text
