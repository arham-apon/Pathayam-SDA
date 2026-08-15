"""Mock Pathayam backend for Package D development.

Stands in for the Identity, Rider, Driver, Matching, Trip, Payment and
Notification services so the RAG service and the frontend can be built and
tested without any other package running. Port 8090.

    uvicorn mock_backend:app --port 8090 --reload

Failure modes for frontend error states and the tool-failure path:
    ?scenario=500   -> upstream error envelope
    ?scenario=slow  -> 6 second delay (client timeout)
    ?scenario=401   -> unauthorised
    MOCK_SCENARIO=500 forces it for every request.
"""
from __future__ import annotations

import asyncio
import copy
import math
import os
from datetime import datetime, timedelta, timezone
from decimal import ROUND_HALF_UP, Decimal
from typing import Any
from uuid import uuid4

from fastapi import Body, FastAPI, Header, HTTPException, Query, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

RIDERS = {
    "11111111-1111-4111-8111-111111111111": {"name": "Nusrat Jahan", "email": "nusrat@example.com", "phone": "+8801711000001", "rating": "4.82", "totalTrips": 34},
    "22222222-2222-4222-8222-222222222222": {"name": "Tanvir Ahmed", "email": "tanvir@example.com", "phone": "+8801711000002", "rating": "4.55", "totalTrips": 12},
    "33333333-3333-4333-8333-333333333333": {"name": "Sadia Islam", "email": "sadia@example.com", "phone": "+8801711000003", "rating": "4.97", "totalTrips": 58},
}
DRIVERS = {
    "44444444-4444-4444-8444-444444444444": {"name": "Rakib Hasan", "email": "rakib@example.com", "phone": "+8801811000001", "rating": "4.88", "status": "AVAILABLE", "vehicleType": "CAR", "licensePlate": "DHA-KA-11-4521", "verificationStatus": "VERIFIED"},
    "55555555-5555-4555-8555-555555555555": {"name": "Jahangir Alam", "email": "jahangir@example.com", "phone": "+8801811000002", "rating": "4.61", "status": "OFFLINE", "vehicleType": "CNG", "licensePlate": "DHA-KA-19-8830", "verificationStatus": "VERIFIED"},
}
# base fare, per km, per minute, minimum fare, cancellation fee
TARIFF = {
    "BIKE": (30, 12, Decimal("1.00"), 50, 20),
    "CNG": (40, 16, Decimal("1.50"), 60, 25),
    "CAR": (50, 22, Decimal("2.00"), 80, 30),
    "PREMIUM": (90, 35, Decimal("3.00"), 150, 50),
}
PASSWORD = "Passw0rd!"


def _money(value: Decimal | int | float | str) -> str:
    return str(Decimal(str(value)).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP))


def _iso(moment: datetime) -> str:
    return moment.astimezone(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def _now() -> datetime:
    return datetime.now(timezone.utc)


def _haversine_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    radius = 6371.0
    dlat, dlon = math.radians(lat2 - lat1), math.radians(lon2 - lon1)
    a = math.sin(dlat / 2) ** 2 + math.cos(math.radians(lat1)) * math.cos(math.radians(lat2)) * math.sin(dlon / 2) ** 2
    return round(radius * 2 * math.asin(math.sqrt(a)), 2)


def _quote(vehicle_type: str, distance_km: float, minutes: int, surge: Decimal = Decimal("1.0")) -> str:
    base, per_km, per_min, minimum, _ = TARIFF[vehicle_type]
    raw = (Decimal(base) + Decimal(per_km) * Decimal(str(distance_km)) + per_min * Decimal(minutes)) * surge
    return _money(max(raw, Decimal(minimum)))


def _trip(idx: int, rider: str, driver: str, status: str, vtype: str, pickup: str, dropoff: str, km: float, minutes: int, days_ago: int) -> dict[str, Any]:
    requested = _now() - timedelta(days=days_ago, minutes=minutes + 5)
    fare = _quote(vtype, km, minutes)
    trip = {
        "tripId": f"aaaaaaaa-0000-4000-8000-{idx:012d}",
        "rideRequestId": f"bbbbbbbb-0000-4000-8000-{idx:012d}",
        "riderId": rider, "driverId": driver, "status": status, "vehicleType": vtype,
        "pickupAddress": pickup, "pickupLatitude": 23.7808 + idx * 0.004, "pickupLongitude": 90.4074 + idx * 0.003,
        "dropoffAddress": dropoff, "dropoffLatitude": 23.7509 + idx * 0.004, "dropoffLongitude": 90.3934 + idx * 0.003,
        "distanceKm": km, "durationMinutes": minutes, "currency": "BDT",
        "fare": fare if status in {"COMPLETED", "PAID"} else None,
        "estimatedFare": fare,
        "requestedAt": _iso(requested), "acceptedAt": _iso(requested + timedelta(minutes=1)),
        "arrivedAt": None, "startedAt": None, "completedAt": None, "cancelledAt": None,
        "riderRating": None, "driverRating": None,
    }
    if status in {"ONGOING", "COMPLETED", "PAID"}:
        trip["arrivedAt"] = _iso(requested + timedelta(minutes=4))
        trip["startedAt"] = _iso(requested + timedelta(minutes=5))
    if status in {"COMPLETED", "PAID"}:
        trip["completedAt"] = _iso(requested + timedelta(minutes=5 + minutes))
        trip["riderRating"] = 5
        trip["driverRating"] = 5
    if status.startswith("CANCELLED"):
        trip["cancelledAt"] = _iso(requested + timedelta(minutes=2))
    return trip


R1, R2, R3 = list(RIDERS)
D1, D2 = list(DRIVERS)
TRIPS: dict[str, dict[str, Any]] = {}
for _t in [
    _trip(1, R1, D1, "PAID", "CAR", "Gulshan 2 Circle", "Banani 11", 6.4, 22, 12),
    _trip(2, R1, D2, "COMPLETED", "CNG", "Dhanmondi 27", "New Market", 4.1, 18, 8),
    _trip(3, R1, D1, "CANCELLED_BY_RIDER", "CAR", "Uttara Sector 7", "Airport Terminal 1", 5.2, 15, 5),
    _trip(4, R2, D1, "PAID", "PREMIUM", "Bashundhara R/A Gate 1", "Gulshan 1", 8.9, 31, 9),
    _trip(5, R2, D2, "ONGOING", "CNG", "Mohakhali Bus Terminal", "Farmgate", 3.3, 14, 0),
    _trip(6, R3, D1, "MATCHED", "CAR", "Motijheel Shapla Chattar", "Paltan", 2.1, 9, 0),
    _trip(7, R3, D2, "PAID", "BIKE", "Mirpur 10 Roundabout", "Kazipara", 2.8, 11, 20),
    _trip(8, R3, D1, "COMPLETED", "CAR", "Shahbagh", "Science Lab", 2.4, 12, 3),
    _trip(9, R2, D1, "CANCELLED_BY_DRIVER", "CAR", "Badda Link Road", "Rampura Bridge", 3.7, 16, 2),
]:
    TRIPS[_t["tripId"]] = _t

OFFERS: dict[str, dict[str, Any]] = {
    "cccccccc-0000-4000-8000-000000000001": {
        "offerId": "cccccccc-0000-4000-8000-000000000001",
        "rideRequestId": TRIPS["aaaaaaaa-0000-4000-8000-000000000006"]["rideRequestId"],
        "driverId": D1, "riderId": R3, "vehicleType": "CAR",
        "pickupAddress": "Motijheel Shapla Chattar", "dropoffAddress": "Paltan",
        "distanceKm": 2.1, "estimatedFare": _quote("CAR", 2.1, 9), "currency": "BDT",
        "expiresAt": _iso(_now() + timedelta(seconds=15)), "expiresInSeconds": 15,
    }
}
NOTIFICATIONS: dict[str, list[dict[str, Any]]] = {
    R1: [{"notificationId": f"dddddddd-0000-4000-8000-{i:012d}", "userId": R1, "type": t, "title": ti, "body": b, "read": r, "createdAt": _iso(_now() - timedelta(hours=i))}
         for i, (t, ti, b, r) in enumerate([
             ("TRIP_COMPLETED", "Trip completed", "Your trip to Banani 11 is complete. Fare BDT 240.80.", False),
             ("PAYMENT_CAPTURED", "Payment received", "BDT 240.80 charged to your wallet.", False),
             ("DRIVER_ARRIVED", "Your driver has arrived", "Rakib Hasan is waiting at Gulshan 2 Circle.", True)], start=1)],
}
app = FastAPI(title="Pathayam mock backend", version="1.0.0")


def _envelope(status: int, error: str, message: str, path: str) -> JSONResponse:
    return JSONResponse(status_code=status, content={
        "timestamp": _iso(_now()), "status": status, "error": error,
        "message": message, "path": path, "correlationId": str(uuid4())})


@app.middleware("http")
async def scenario_middleware(request: Request, call_next):
    scenario = request.query_params.get("scenario") or os.getenv("MOCK_SCENARIO", "")
    if scenario == "500":
        return _envelope(500, "INTERNAL_ERROR", "Injected failure scenario", request.url.path)
    if scenario == "401":
        return _envelope(401, "UNAUTHORIZED", "Injected authentication failure", request.url.path)
    if scenario == "slow":
        await asyncio.sleep(6)
    return await call_next(request)


# Added last so it wraps everything else: the browser needs the CORS headers on the
# injected failure responses too, or a scenario=500 shows up in the frontend as an
# opaque "Failed to fetch" instead of the 500 the test is trying to exercise.
app.add_middleware(CORSMiddleware, allow_origins=["http://localhost:3000"],
                   allow_credentials=True, allow_methods=["*"], allow_headers=["*"])


@app.exception_handler(HTTPException)
async def http_exception_handler(request: Request, exc: HTTPException) -> JSONResponse:
    names = {400: "VALIDATION_ERROR", 401: "UNAUTHORIZED", 403: "FORBIDDEN", 404: "NOT_FOUND", 409: "CONFLICT"}
    return _envelope(exc.status_code, names.get(exc.status_code, "ERROR"), str(exc.detail), request.url.path)


def caller(x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> str:
    """Dev-mode identity. The real gateway derives this from the JWT."""
    if not x_user_id or x_user_id not in RIDERS and x_user_id not in DRIVERS:
        raise HTTPException(status_code=401, detail="X-User-Id header missing or unknown")
    return x_user_id


def _page(items: list[dict[str, Any]], page: int, size: int) -> dict[str, Any]:
    window = items[page * size: page * size + size]
    return {"content": window, "page": page, "size": size, "totalElements": len(items),
            "totalPages": max(1, -(-len(items) // size))}


@app.post("/auth/login")
async def login(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
    match = next((uid for uid, u in {**RIDERS, **DRIVERS}.items() if u["email"] == body.get("email")), None)
    if match is None or body.get("password") != PASSWORD:
        raise HTTPException(status_code=401, detail="Invalid email or password")
    return {"accessToken": f"mock-access-{match}", "refreshToken": f"mock-refresh-{match}",
            "tokenType": "Bearer", "expiresIn": 900, "userId": match,
            "roles": ["RIDER"] if match in RIDERS else ["DRIVER"]}


@app.post("/auth/register", status_code=201)
async def register(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
    user_id = str(uuid4())
    RIDERS[user_id] = {"name": body.get("fullName", "New Rider"), "email": body.get("email", ""),
                       "phone": body.get("phone", ""), "rating": "5.00", "totalTrips": 0}
    return {"userId": user_id, "email": body.get("email"), "roles": [body.get("role", "RIDER")]}


@app.get("/auth/me")
async def me(x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    profile = {**RIDERS, **DRIVERS}[uid]
    return {"userId": uid, "email": profile["email"], "fullName": profile["name"],
            "phone": profile["phone"], "roles": ["RIDER"] if uid in RIDERS else ["DRIVER"], "enabled": True}


@app.get("/riders/me")
async def rider_me(x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    if uid not in RIDERS:
        raise HTTPException(status_code=404, detail="Rider profile not found")
    p = RIDERS[uid]
    return {"riderId": uid, "fullName": p["name"], "email": p["email"], "phone": p["phone"],
            "rating": p["rating"], "totalTrips": p["totalTrips"], "status": "ACTIVE"}


@app.post("/riders/me/fare-estimate")
async def fare_estimate(body: dict[str, Any] = Body(...), x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    caller(x_user_id)
    vehicle_type = body.get("vehicleType", "CAR")
    if vehicle_type not in TARIFF:
        raise HTTPException(status_code=400, detail=f"Unknown vehicleType {vehicle_type}")
    km = _haversine_km(float(body["pickupLatitude"]), float(body["pickupLongitude"]),
                       float(body["dropoffLatitude"]), float(body["dropoffLongitude"]))
    minutes = max(5, int(km * 3.5))
    return {"distanceKm": km, "estimatedDurationMinutes": minutes,
            "estimatedFare": _quote(vehicle_type, km, minutes), "currency": "BDT",
            "surgeMultiplier": "1.0", "vehicleType": vehicle_type}


@app.post("/riders/me/requests", status_code=201)
async def create_request(body: dict[str, Any] = Body(...), x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    request_id = str(uuid4())
    km = _haversine_km(float(body["pickupLatitude"]), float(body["pickupLongitude"]),
                       float(body["dropoffLatitude"]), float(body["dropoffLongitude"]))
    minutes = max(5, int(km * 3.5))
    record = {"rideRequestId": request_id, "riderId": uid, "status": "PENDING",
              "vehicleType": body.get("vehicleType", "CAR"),
              "pickupAddress": body.get("pickupAddress", ""), "dropoffAddress": body.get("dropoffAddress", ""),
              "pickupLatitude": body["pickupLatitude"], "pickupLongitude": body["pickupLongitude"],
              "dropoffLatitude": body["dropoffLatitude"], "dropoffLongitude": body["dropoffLongitude"],
              "distanceKm": km, "estimatedFare": _quote(body.get("vehicleType", "CAR"), km, minutes),
              "currency": "BDT", "requestedAt": _iso(_now()), "tripId": None}
    REQUESTS[request_id] = record
    return record


REQUESTS: dict[str, dict[str, Any]] = {}


@app.get("/riders/me/requests/{request_id}")
async def get_request(request_id: str, x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    record = REQUESTS.get(request_id)
    if record is None or record["riderId"] != uid:
        raise HTTPException(status_code=404, detail="Ride request not found")
    return record


# response_model=None is required on the 204 routes: `from __future__ import annotations`
# turns `-> None` into the string "None", which FastAPI resolves to NoneType — a truthy
# class — and then asserts that a 204 must not have a response body.
@app.post("/riders/me/requests/{request_id}/cancel", status_code=204, response_model=None)
async def cancel_request(request_id: str, x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> None:
    uid = caller(x_user_id)
    record = REQUESTS.get(request_id)
    if record is None or record["riderId"] != uid:
        raise HTTPException(status_code=404, detail="Ride request not found")
    record["status"] = "CANCELLED_BY_RIDER"


@app.get("/riders/me/trips")
async def rider_trips(page: int = Query(0, ge=0), size: int = Query(10, ge=1, le=50),
                      status: str | None = None,
                      x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    items = [t for t in TRIPS.values() if t["riderId"] == uid and (status is None or t["status"] == status)]
    return _page(sorted(items, key=lambda t: t["requestedAt"], reverse=True), page, size)


@app.get("/drivers/me")
async def driver_me(x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    if uid not in DRIVERS:
        raise HTTPException(status_code=404, detail="Driver profile not found")
    p = DRIVERS[uid]
    return {"driverId": uid, "fullName": p["name"], "email": p["email"], "phone": p["phone"],
            "rating": p["rating"], "status": p["status"], "verificationStatus": p["verificationStatus"],
            "vehicle": {"vehicleType": p["vehicleType"], "licensePlate": p["licensePlate"]}}


@app.patch("/drivers/me/status")
async def driver_status(body: dict[str, Any] = Body(...), x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    if uid not in DRIVERS:
        raise HTTPException(status_code=404, detail="Driver profile not found")
    new_status = body.get("status")
    if new_status not in {"AVAILABLE", "BUSY", "OFFLINE"}:
        raise HTTPException(status_code=400, detail="status must be AVAILABLE, BUSY or OFFLINE")
    DRIVERS[uid]["status"] = new_status
    return {"driverId": uid, "status": new_status, "updatedAt": _iso(_now())}


@app.post("/drivers/me/location", status_code=204, response_model=None)
async def driver_location(body: dict[str, Any] = Body(...), x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> None:
    uid = caller(x_user_id)
    if uid not in DRIVERS:
        raise HTTPException(status_code=404, detail="Driver profile not found")
    LOCATIONS[uid] = {"latitude": body["latitude"], "longitude": body["longitude"],
                      "heading": body.get("heading", 0), "recordedAt": _iso(_now())}


LOCATIONS: dict[str, dict[str, Any]] = {D1: {"latitude": 23.7806, "longitude": 90.4072, "heading": 45, "recordedAt": _iso(_now())}}


@app.get("/drivers/me/trips")
async def driver_trips(page: int = Query(0, ge=0), size: int = Query(10, ge=1, le=50),
                       x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    items = [t for t in TRIPS.values() if t["driverId"] == uid]
    return _page(sorted(items, key=lambda t: t["requestedAt"], reverse=True), page, size)


@app.get("/drivers/me/earnings")
async def driver_earnings(from_: str | None = Query(default=None, alias="from"), to: str | None = None,
                          x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    earned = [t for t in TRIPS.values()
              if t["driverId"] == uid and t["status"] == "PAID"
              and (from_ is None or t["completedAt"] >= from_) and (to is None or t["completedAt"] <= to)]
    gross = sum((Decimal(t["fare"]) for t in earned), Decimal(0))
    return {"driverId": uid, "from": from_, "to": to, "tripCount": len(earned),
            "grossEarnings": _money(gross), "platformCommission": _money(gross * Decimal("0.20")),
            "netEarnings": _money(gross * Decimal("0.80")), "currency": "BDT",
            "trips": sorted(earned, key=lambda t: t["completedAt"], reverse=True)}


@app.get("/matching/offers/mine")
async def my_offers(x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> list[dict[str, Any]]:
    uid = caller(x_user_id)
    # The expiry is stamped on read, not at import. A fixed timestamp baked in at module
    # load is already stale fifteen seconds later, so every UI test would see an expired
    # offer and no card. The real matching service only ever returns live offers too.
    return [{**o, "expiresAt": _iso(_now() + timedelta(seconds=o["expiresInSeconds"]))}
            for o in OFFERS.values() if o["driverId"] == uid]


@app.post("/matching/offers/{offer_id}/accept")
async def accept_offer(offer_id: str, x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    offer = OFFERS.get(offer_id)
    if offer is None or offer["driverId"] != uid:
        raise HTTPException(status_code=404, detail="Offer not found")
    trip = next(t for t in TRIPS.values() if t["rideRequestId"] == offer["rideRequestId"])
    del OFFERS[offer_id]
    return {"tripId": trip["tripId"], "rideRequestId": offer["rideRequestId"], "acceptedAt": _iso(_now())}


@app.post("/matching/offers/{offer_id}/reject", status_code=204, response_model=None)
async def reject_offer(offer_id: str, x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> None:
    uid = caller(x_user_id)
    offer = OFFERS.get(offer_id)
    if offer is None or offer["driverId"] != uid:
        raise HTTPException(status_code=404, detail="Offer not found")
    del OFFERS[offer_id]


def _participant_trip(trip_id: str, uid: str) -> dict[str, Any]:
    """Ownership gate. A non-participant gets 404, never 403 — a 403 confirms the trip exists."""
    trip = TRIPS.get(trip_id)
    if trip is None or uid not in (trip["riderId"], trip["driverId"]):
        raise HTTPException(status_code=404, detail="Trip not found")
    return trip


@app.get("/trips/mine")
async def my_trips(page: int = Query(0, ge=0), size: int = Query(10, ge=1, le=50),
                   x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    items = [t for t in TRIPS.values() if uid in (t["riderId"], t["driverId"])]
    return _page(sorted(items, key=lambda t: t["requestedAt"], reverse=True), page, size)


@app.get("/trips/{trip_id}")
async def get_trip(trip_id: str, x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    trip = _participant_trip(trip_id, caller(x_user_id))
    return {**trip, "driverLocation": LOCATIONS.get(trip["driverId"])}


@app.post("/trips/{trip_id}/{action}")
async def trip_transition(trip_id: str, action: str, body: dict[str, Any] | None = Body(default=None),
                          x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> Any:
    uid = caller(x_user_id)
    trip = _participant_trip(trip_id, uid)
    if action == "rate":
        if trip["status"] not in {"COMPLETED", "PAID"}:
            raise HTTPException(status_code=409, detail="A trip can only be rated once it is complete")
        key = "riderRating" if uid == trip["driverId"] else "driverRating"
        if trip[key] is not None:
            raise HTTPException(status_code=409, detail="Already rated")
        trip[key] = int((body or {}).get("score", 5))
        return JSONResponse(status_code=201, content={"tripId": trip_id, "score": trip[key], "ratedAt": _iso(_now())})
    transitions = {"arrive": ("MATCHED", "ARRIVED", "arrivedAt"), "start": ("ARRIVED", "ONGOING", "startedAt"),
                   "complete": ("ONGOING", "COMPLETED", "completedAt"), "cancel": (None, "CANCELLED_BY_RIDER", "cancelledAt")}
    if action not in transitions:
        raise HTTPException(status_code=404, detail=f"Unknown trip action {action}")
    required, new_status, stamp = transitions[action]
    if required is not None and trip["status"] != required:
        raise HTTPException(status_code=409, detail=f"Cannot {action} a trip in status {trip['status']}")
    if action == "cancel":
        new_status = "CANCELLED_BY_DRIVER" if uid == trip["driverId"] else "CANCELLED_BY_RIDER"
    trip["status"], trip[stamp] = new_status, _iso(_now())
    if action == "complete":
        trip["fare"] = trip["estimatedFare"]
    return trip


@app.get("/payments/trip/{trip_id}")
async def trip_payments(trip_id: str, x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> list[dict[str, Any]]:
    trip = _participant_trip(trip_id, caller(x_user_id))
    if trip["status"] != "PAID":
        return []
    return [{"paymentId": trip["tripId"].replace("aaaaaaaa", "eeeeeeee"), "tripId": trip_id,
             "amount": trip["fare"], "currency": "BDT", "status": "CAPTURED", "method": "WALLET",
             "capturedAt": trip["completedAt"]}]


@app.get("/notifications")
async def notifications(unreadOnly: bool = False, page: int = Query(0, ge=0), size: int = Query(10, ge=1, le=50),
                        x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> dict[str, Any]:
    uid = caller(x_user_id)
    items = [n for n in NOTIFICATIONS.get(uid, []) if not unreadOnly or not n["read"]]
    return _page(items, page, size)


@app.post("/notifications/{notification_id}/read", status_code=204, response_model=None)
async def mark_read(notification_id: str, x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> None:
    uid = caller(x_user_id)
    for n in NOTIFICATIONS.get(uid, []):
        if n["notificationId"] == notification_id:
            n["read"] = True
            return
    raise HTTPException(status_code=404, detail="Notification not found")


@app.get("/health")
async def health() -> dict[str, str]:
    return {"status": "UP"}


_SEED = copy.deepcopy({"trips": TRIPS, "offers": OFFERS, "drivers": DRIVERS,
                       "riders": RIDERS, "notifications": NOTIFICATIONS})


@app.post("/__test__/reset", status_code=204, response_model=None)
async def reset() -> None:
    """Restore the seed. The state here is process-global and every accept, cancel or
    status change mutates it, so a suite that runs more than once against one process
    needs a way back to a known start."""
    for name, store in (("trips", TRIPS), ("offers", OFFERS), ("drivers", DRIVERS),
                        ("riders", RIDERS), ("notifications", NOTIFICATIONS)):
        store.clear()
        store.update(copy.deepcopy(_SEED[name]))
    REQUESTS.clear()
