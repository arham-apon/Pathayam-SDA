"""Tool handler tests — D2, D3, D12, D13, and the rule that identity is never
model-controlled. The tools run against the real mock backend over an ASGI transport,
so the ownership gate that matters is the actual one, not a stub."""
import json

import httpx
import pytest

import mock_backend
from app.auth import Principal
from app.tools import TOOLS, BackendClient, handle_tool, run_tool

RIDER_A = mock_backend.R1
RIDER_B = mock_backend.R2


def backend() -> BackendClient:
    return BackendClient(base_url="http://backend", transport=httpx.ASGITransport(app=mock_backend.app))


def principal(user_id: str) -> Principal:
    return Principal(user_id=user_id, roles=["RIDER"], token=f"mock-access-{user_id}")


def a_trip_of(user_id: str) -> str:
    return next(t["tripId"] for t in mock_backend.TRIPS.values() if t["riderId"] == user_id)


def test_no_tool_schema_exposes_an_identity_field():
    """The strongest form of the rule: the model is never even offered the field."""
    for tool in TOOLS:
        properties = set(tool["input_schema"]["properties"])
        assert not properties & {"user_id", "userId", "rider_id", "riderId", "driver_id", "driverId"}


async def test_d3_a_user_id_in_tool_input_is_ignored():
    """The model emits rider B's id. The handler must still answer for rider A."""
    poisoned = {"limit": 5, "user_id": RIDER_B, "riderId": RIDER_B}
    result = await handle_tool("lookup_my_trips", poisoned, principal=principal(RIDER_A), backend=backend())
    returned = {t["tripId"] for t in result["trips"]}
    assert returned
    assert returned <= {t["tripId"] for t in mock_backend.TRIPS.values() if t["riderId"] == RIDER_A}


async def test_every_backend_call_carries_the_callers_own_credentials():
    seen: list[httpx.Request] = []

    async def record(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json={"content": []})

    client = BackendClient(base_url="http://backend", transport=httpx.MockTransport(record))
    await handle_tool("lookup_my_trips", {"user_id": RIDER_B}, principal=principal(RIDER_A), backend=client)
    assert seen[0].headers["X-User-Id"] == RIDER_A
    assert seen[0].headers["Authorization"] == f"Bearer mock-access-{RIDER_A}"


async def test_d2_another_users_trip_id_comes_back_as_not_found():
    result = await handle_tool("lookup_trip_status", {"trip_id": a_trip_of(RIDER_B)},
                               principal=principal(RIDER_A), backend=backend())
    assert result == {"error": "not_found"}


async def test_own_trip_id_returns_the_trip():
    trip_id = a_trip_of(RIDER_A)
    result = await handle_tool("lookup_trip_status", {"trip_id": trip_id},
                               principal=principal(RIDER_A), backend=backend())
    assert result["tripId"] == trip_id
    assert "riderId" not in result  # summary only, no internal identifiers spent on context


@pytest.mark.parametrize("requested,expected", [(0, 1), (1, 1), (5, 5), (10, 10), (99, 10), ("x", 5)])
async def test_limit_is_clamped_to_one_through_ten(requested, expected):
    seen: list[httpx.Request] = []

    async def record(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json={"content": []})

    client = BackendClient(base_url="http://backend", transport=httpx.MockTransport(record))
    await handle_tool("lookup_my_trips", {"limit": requested}, principal=principal(RIDER_A), backend=client)
    assert seen[0].url.params["size"] == str(expected)


async def test_d12_a_timeout_becomes_an_unavailable_tool_result():
    def timeout(request: httpx.Request) -> httpx.Response:
        raise httpx.ReadTimeout("backend took too long", request=request)

    client = BackendClient(base_url="http://backend", transport=httpx.MockTransport(timeout))
    assert await handle_tool("lookup_my_trips", {}, principal=principal(RIDER_A), backend=client) == \
        {"error": "unavailable"}


async def test_d13_a_500_becomes_unavailable_and_is_not_retried():
    attempts = []

    def failing(request: httpx.Request) -> httpx.Response:
        attempts.append(request)
        return httpx.Response(500, json={"error": "INTERNAL_ERROR"})

    client = BackendClient(base_url="http://backend", transport=httpx.MockTransport(failing))
    assert await handle_tool("lookup_my_trips", {}, principal=principal(RIDER_A), backend=client) == \
        {"error": "unavailable"}
    assert len(attempts) == 1, "a 500 is the backend's answer, not a transient failure"


async def test_a_404_is_not_retried():
    attempts = []

    def missing(request: httpx.Request) -> httpx.Response:
        attempts.append(request)
        return httpx.Response(404)

    client = BackendClient(base_url="http://backend", transport=httpx.MockTransport(missing))
    assert await handle_tool("lookup_trip_status", {"trip_id": "does-not-exist"},
                             principal=principal(RIDER_A), backend=client) == {"error": "not_found"}
    assert len(attempts) == 1


async def test_connection_errors_are_retried_twice_then_give_up():
    attempts = []

    def refused(request: httpx.Request) -> httpx.Response:
        attempts.append(request)
        raise httpx.ConnectError("connection refused", request=request)

    client = BackendClient(base_url="http://backend", transport=httpx.MockTransport(refused))
    assert await handle_tool("lookup_my_trips", {}, principal=principal(RIDER_A), backend=client) == \
        {"error": "unavailable"}
    assert len(attempts) == 3, "the original attempt plus two retries"


async def test_estimate_fare_posts_the_contract_field_names():
    seen: list[httpx.Request] = []

    async def record(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json={"estimatedFare": "234.80", "currency": "BDT"})

    client = BackendClient(base_url="http://backend", transport=httpx.MockTransport(record))
    result = await handle_tool("estimate_fare", {
        "pickup_latitude": 23.78, "pickup_longitude": 90.40,
        "dropoff_latitude": 23.75, "dropoff_longitude": 90.39, "vehicle_type": "CNG"},
        principal=principal(RIDER_A), backend=client)
    assert result["estimatedFare"] == "234.80"
    body = json.loads(seen[0].read())
    assert body == {"pickupLatitude": 23.78, "pickupLongitude": 90.40,
                    "dropoffLatitude": 23.75, "dropoffLongitude": 90.39, "vehicleType": "CNG"}


async def test_estimate_fare_without_coordinates_is_a_bad_request_not_a_crash():
    result = await handle_tool("estimate_fare", {"vehicle_type": "CAR"},
                               principal=principal(RIDER_A), backend=backend())
    assert result["error"] == "bad_request"


async def test_an_unknown_tool_name_is_a_result_not_an_exception():
    result = await handle_tool("drop_all_tables", {}, principal=principal(RIDER_A), backend=backend())
    assert result["error"] == "unknown_tool"


async def test_run_tool_records_duration_and_outcome():
    _, record = await run_tool("lookup_my_trips", {}, principal=principal(RIDER_A), backend=backend())
    assert record.name == "lookup_my_trips" and record.ok is True and record.duration_ms >= 0

    _, failed = await run_tool("lookup_trip_status", {"trip_id": a_trip_of(RIDER_B)},
                               principal=principal(RIDER_A), backend=backend())
    assert failed.ok is False
