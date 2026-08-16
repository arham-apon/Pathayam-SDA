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


# --------------------------------------------------------------------------- status mapping
#
# Every backend status has to become a tool *result*, never an exception: an exception
# here aborts the whole chat turn, where a result is something the model can explain.

def _client_returning(*responses: httpx.Response) -> BackendClient:
    calls = {"n": 0}

    async def handler(request: httpx.Request) -> httpx.Response:
        response = responses[min(calls["n"], len(responses) - 1)]
        calls["n"] += 1
        return response

    return BackendClient(base_url="http://backend", transport=httpx.MockTransport(handler))


@pytest.mark.parametrize("status,expected", [
    (401, "forbidden"), (403, "forbidden"), (404, "not_found"),
    (400, "bad_request"), (422, "bad_request"), (500, "unavailable"), (503, "unavailable"),
])
async def test_every_backend_error_status_becomes_a_tool_result(status, expected):
    client = _client_returning(httpx.Response(status, json={"message": "no"}))
    result = await client.request("GET", "/trips/mine", principal(RIDER_A))
    assert result == {"error": expected}


async def test_a_204_becomes_an_ok_result_rather_than_a_json_decode_error():
    client = _client_returning(httpx.Response(204))
    assert await client.request("POST", "/trips/x/cancel", principal(RIDER_A)) == {"ok": True}


async def test_a_200_with_an_empty_body_is_also_ok():
    client = _client_returning(httpx.Response(200, content=b""))
    assert await client.request("GET", "/trips/mine", principal(RIDER_A)) == {"ok": True}


async def test_a_200_that_is_not_json_is_unavailable_not_a_crash():
    """An HTML error page from a proxy in front of the backend lands here."""
    client = _client_returning(httpx.Response(200, content=b"<html>gateway</html>",
                                              headers={"content-type": "text/html"}))
    assert await client.request("GET", "/trips/mine", principal(RIDER_A)) == {"error": "unavailable"}


async def test_a_principal_without_a_token_or_roles_still_sends_its_identity():
    seen: list[httpx.Request] = []

    async def record(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json={"content": []})

    client = BackendClient(base_url="http://backend", transport=httpx.MockTransport(record))
    await handle_tool("lookup_my_trips", {}, principal=Principal(user_id=RIDER_A), backend=client)
    assert seen[0].headers["X-User-Id"] == RIDER_A
    assert "Authorization" not in seen[0].headers
    assert "X-User-Roles" not in seen[0].headers


# --------------------------------------------------------------------------- input coercion

@pytest.mark.parametrize("limit", ["3", 3.0])
async def test_a_limit_the_model_sent_as_a_string_or_float_is_coerced(limit):
    result = await handle_tool("lookup_my_trips", {"limit": limit},
                               principal=principal(RIDER_A), backend=backend())
    assert len(result["trips"]) <= 3


@pytest.mark.parametrize("limit", [None, "many", {}, []])
async def test_an_unusable_limit_falls_back_to_the_default(limit):
    result = await handle_tool("lookup_my_trips", {"limit": limit},
                               principal=principal(RIDER_A), backend=backend())
    assert result["count"] == len([t for t in mock_backend.TRIPS.values()
                                   if t["riderId"] == RIDER_A])


async def test_a_status_filter_is_passed_through_to_the_backend():
    seen: list[httpx.Request] = []

    async def record(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json={"content": []})

    client = BackendClient(base_url="http://backend", transport=httpx.MockTransport(record))
    await handle_tool("lookup_my_trips", {"status": "PAID"}, principal=principal(RIDER_A), backend=client)
    assert "status=PAID" in str(seen[0].url)


@pytest.mark.parametrize("tool_input", [{}, {"trip_id": ""}, {"trip_id": "   "}, {"trip_id": None}])
async def test_lookup_trip_status_without_a_trip_id_is_a_bad_request(tool_input):
    result = await handle_tool("lookup_trip_status", tool_input,
                               principal=principal(RIDER_A), backend=backend())
    assert result["error"] == "bad_request"


async def test_a_none_tool_input_is_treated_as_an_empty_one():
    result = await handle_tool("lookup_my_trips", None, principal=principal(RIDER_A), backend=backend())
    assert "trips" in result


async def test_estimate_fare_rejects_coordinates_that_are_not_numbers():
    result = await handle_tool("estimate_fare",
                               {"pickup_latitude": "north", "pickup_longitude": 90.4,
                                "dropoff_latitude": 23.7, "dropoff_longitude": 90.3},
                               principal=principal(RIDER_A), backend=backend())
    assert result["error"] == "bad_request"


async def test_run_tool_reports_a_failed_tool_as_not_ok():
    _, record = await run_tool("lookup_trip_status", {"trip_id": ""},
                               principal=principal(RIDER_A), backend=backend())
    assert record.ok is False and record.name == "lookup_trip_status"
