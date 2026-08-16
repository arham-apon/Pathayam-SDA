"""Assistant tools — the only path from the model to live platform data.

THE RULE, no exceptions: the tool handler takes the user id from the authenticated
request, never from the model's tool input. No tool schema below contains a user_id,
rider_id or driver_id field, and if the model invents one the handler ignores it.

Two independent defences, both required:
  1. Identity is never model-controlled (the handler signature takes `principal`).
  2. Every backend call carries the caller's own token, so the backend's ownership check
     is a second gate. A prompt-injected trip_id belonging to somebody else comes back
     404 and becomes {"error": "not_found"} — a tool result, not a leak and not a crash.
"""
from __future__ import annotations

import time
from dataclasses import dataclass
from typing import Any

import httpx
from tenacity import retry, retry_if_exception_type, stop_after_attempt, wait_fixed

from app.auth import Principal
from app.config import get_settings

MAX_TOOL_ITERATIONS = 4
IDENTITY_KEYS = {"user_id", "userId", "rider_id", "riderId", "driver_id", "driverId", "caller_id"}

TOOLS: list[dict[str, Any]] = [
    {
        "name": "lookup_my_trips",
        "description": ("Look up the current user's own recent trips. Returns trip id, status, "
                        "pickup and dropoff addresses, distance, fare and dates. Call this when "
                        "the user asks about their own ride history, a past fare, or a recent trip."),
        "input_schema": {
            "type": "object",
            "properties": {
                "limit": {"type": "integer", "description": "How many recent trips, 1 to 10", "default": 5},
                "status": {"type": "string", "description": "Optional filter",
                           "enum": ["MATCHED", "ONGOING", "COMPLETED", "PAID",
                                    "CANCELLED_BY_RIDER", "CANCELLED_BY_DRIVER"]},
            },
            "required": [],
        },
    },
    {
        "name": "lookup_trip_status",
        "description": ("Get the live status of one of the current user's trips, including the "
                        "driver's progress. Call this when the user asks where their driver is "
                        "or what is happening with a specific trip."),
        "input_schema": {
            "type": "object",
            "properties": {"trip_id": {"type": "string", "description": "The trip UUID"}},
            "required": ["trip_id"],
        },
    },
    {
        "name": "estimate_fare",
        "description": ("Estimate the fare for a trip between two points. Call this when the user "
                        "asks how much a ride would cost."),
        "input_schema": {
            "type": "object",
            "properties": {
                "pickup_latitude": {"type": "number"}, "pickup_longitude": {"type": "number"},
                "dropoff_latitude": {"type": "number"}, "dropoff_longitude": {"type": "number"},
                "vehicle_type": {"type": "string", "enum": ["BIKE", "CNG", "CAR", "PREMIUM"], "default": "CAR"},
            },
            "required": ["pickup_latitude", "pickup_longitude", "dropoff_latitude", "dropoff_longitude"],
        },
    },
]

TOOL_NAMES = {tool["name"] for tool in TOOLS}


@dataclass
class ToolCallRecord:
    name: str
    duration_ms: int
    ok: bool


class BackendClient:
    """Thin HTTP client for the platform. Every request carries the caller's credentials."""

    def __init__(self, base_url: str | None = None, timeout: float | None = None,
                 transport: httpx.AsyncBaseTransport | None = None):
        settings = get_settings()
        self.base_url = (base_url or settings.backend_base_url).rstrip("/")
        self.timeout = settings.backend_timeout_seconds if timeout is None else timeout
        # Tests mount the mock backend's ASGI app here, so the tool path is exercised
        # end to end without binding a port.
        self.transport = transport

    def _headers(self, principal: Principal) -> dict[str, str]:
        headers = {"X-User-Id": principal.user_id, "Accept": "application/json"}
        if principal.token:
            headers["Authorization"] = f"Bearer {principal.token}"
        if principal.roles:
            headers["X-User-Roles"] = ",".join(principal.roles)
        return headers

    # Retries cover connection failures only. A 404 is a fact and a 500 is the backend's
    # answer; repeating either just multiplies the latency the user is waiting through.
    @retry(retry=retry_if_exception_type((httpx.ConnectError, httpx.ConnectTimeout)),
           stop=stop_after_attempt(3), wait=wait_fixed(0.2), reraise=True)
    async def _send(self, method: str, path: str, principal: Principal,
                    params: dict | None = None, json: Any | None = None) -> httpx.Response:
        async with httpx.AsyncClient(timeout=self.timeout, base_url=self.base_url,
                                     transport=self.transport) as client:
            return await client.request(method, path, headers=self._headers(principal),
                                        params=params, json=json)

    async def request(self, method: str, path: str, principal: Principal,
                      params: dict | None = None, json: Any | None = None) -> dict[str, Any]:
        """Never raises. Every failure becomes a tool result the model can reason about."""
        try:
            response = await self._send(method, path, principal, params=params, json=json)
        except httpx.HTTPError:
            return {"error": "unavailable"}
        if response.status_code == 404:
            return {"error": "not_found"}
        if response.status_code in (401, 403):
            return {"error": "forbidden"}
        if response.status_code >= 500:
            return {"error": "unavailable"}
        if response.status_code >= 400:
            return {"error": "bad_request"}
        if response.status_code == 204 or not response.content:
            return {"ok": True}
        try:
            return response.json()
        except ValueError:
            return {"error": "unavailable"}


def _trip_summary(trip: dict[str, Any]) -> dict[str, Any]:
    """Only the fields the assistant needs. Sending whole trip records would spend context
    on internal identifiers the model has no use for."""
    return {key: trip.get(key) for key in
            ("tripId", "status", "vehicleType", "pickupAddress", "dropoffAddress",
             "distanceKm", "durationMinutes", "fare", "currency", "requestedAt", "completedAt")}


async def handle_tool(name: str, tool_input: dict[str, Any], *, principal: Principal,
                      backend: BackendClient | None = None) -> dict[str, Any]:
    """Execute one tool call. `principal` is the authenticated caller; `tool_input` never
    contributes identity, whatever the model put in it."""
    backend = backend or BackendClient()
    tool_input = {k: v for k, v in (tool_input or {}).items() if k not in IDENTITY_KEYS}

    if name == "lookup_my_trips":
        try:
            limit = min(max(int(tool_input.get("limit", 5)), 1), 10)
        except (TypeError, ValueError):
            limit = 5
        params: dict[str, Any] = {"size": limit, "page": 0}
        if tool_input.get("status"):
            params["status"] = tool_input["status"]
        # /trips/mine rather than /riders/me/trips: it is the role-agnostic endpoint, so a
        # driver asking about their own last trip works through the same handler.
        result = await backend.request("GET", "/trips/mine", principal, params=params)
        if "error" in result:
            return result
        trips = [_trip_summary(t) for t in result.get("content", [])][:limit]
        return {"trips": trips, "count": len(trips)}

    if name == "lookup_trip_status":
        # `or ""` and not a default: the model sends an explicit null often enough, and
        # `str(None)` is "None", which would go out as a real request for /trips/None.
        trip_id = str(tool_input.get("trip_id") or "").strip()
        if not trip_id:
            return {"error": "bad_request", "message": "trip_id is required"}
        result = await backend.request("GET", f"/trips/{trip_id}", principal)
        if "error" in result:
            return result
        summary = _trip_summary(result)
        summary["driverLocation"] = result.get("driverLocation")
        return summary

    if name == "estimate_fare":
        try:
            body = {
                "pickupLatitude": float(tool_input["pickup_latitude"]),
                "pickupLongitude": float(tool_input["pickup_longitude"]),
                "dropoffLatitude": float(tool_input["dropoff_latitude"]),
                "dropoffLongitude": float(tool_input["dropoff_longitude"]),
                "vehicleType": tool_input.get("vehicle_type", "CAR"),
            }
        except (KeyError, TypeError, ValueError):
            return {"error": "bad_request", "message": "pickup and dropoff coordinates are required"}
        return await backend.request("POST", "/riders/me/fare-estimate", principal, json=body)

    return {"error": "unknown_tool", "message": f"No tool named {name}"}


async def run_tool(name: str, tool_input: dict[str, Any], *, principal: Principal,
                   backend: BackendClient | None = None) -> tuple[dict[str, Any], ToolCallRecord]:
    started = time.perf_counter()
    result = await handle_tool(name, tool_input, principal=principal, backend=backend)
    elapsed_ms = int((time.perf_counter() - started) * 1000)
    return result, ToolCallRecord(name=name, duration_ms=elapsed_ms, ok="error" not in result)
