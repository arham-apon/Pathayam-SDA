"""The mock backend is a fixture, but an over-permissive fixture hides real leaks,
so its ownership gate and its money formatting are worth pinning down."""
from decimal import Decimal

import pytest
from fastapi.testclient import TestClient

import mock_backend
from mock_backend import D1, R1, R2, app

client = TestClient(app)


def as_(user_id: str) -> dict[str, str]:
    return {"X-User-Id": user_id}


def test_seed_has_the_variety_the_tests_need():
    assert len(mock_backend.RIDERS) >= 3
    assert len(mock_backend.DRIVERS) >= 2
    assert len(mock_backend.TRIPS) >= 8
    statuses = {t["status"] for t in mock_backend.TRIPS.values()}
    assert {"MATCHED", "ONGOING", "COMPLETED", "PAID", "CANCELLED_BY_RIDER"} <= statuses


def test_money_is_always_a_two_decimal_string():
    body = client.post("/riders/me/fare-estimate", headers=as_(R1), json={
        "pickupLatitude": 23.7808, "pickupLongitude": 90.4074,
        "dropoffLatitude": 23.7509, "dropoffLongitude": 90.3934, "vehicleType": "CAR"}).json()
    assert isinstance(body["estimatedFare"], str)
    assert Decimal(body["estimatedFare"]) == Decimal(body["estimatedFare"]).quantize(Decimal("0.01"))
    assert body["currency"] == "BDT"


def test_minimum_fare_floor_applies():
    body = client.post("/riders/me/fare-estimate", headers=as_(R1), json={
        "pickupLatitude": 23.7808, "pickupLongitude": 90.4074,
        "dropoffLatitude": 23.7809, "dropoffLongitude": 90.4075, "vehicleType": "CAR"}).json()
    assert Decimal(body["estimatedFare"]) >= Decimal("80.00")


def test_trip_ownership_is_enforced():
    """D2's second gate. A non-participant must get 404, not the trip."""
    mine = client.get("/riders/me/trips", headers=as_(R1)).json()["content"][0]
    assert client.get(f"/trips/{mine['tripId']}", headers=as_(R1)).status_code == 200
    assert client.get(f"/trips/{mine['tripId']}", headers=as_(R2)).status_code == 404


def test_driver_sees_only_their_own_trips():
    for trip in client.get("/drivers/me/trips", headers=as_(D1)).json()["content"]:
        assert trip["driverId"] == D1


def test_missing_identity_is_401():
    assert client.get("/riders/me").status_code == 401


@pytest.mark.parametrize("scenario,expected", [("500", 500), ("401", 401)])
def test_failure_scenarios(scenario: str, expected: int):
    response = client.get(f"/riders/me?scenario={scenario}", headers=as_(R1))
    assert response.status_code == expected
    assert set(response.json()) == {"timestamp", "status", "error", "message", "path", "correlationId"}


def test_earnings_split_is_eighty_twenty():
    body = client.get("/drivers/me/earnings", headers=as_(D1)).json()
    assert Decimal(body["netEarnings"]) + Decimal(body["platformCommission"]) == Decimal(body["grossEarnings"])
    assert Decimal(body["platformCommission"]) == (Decimal(body["grossEarnings"]) * Decimal("0.20")).quantize(Decimal("0.01"))


def test_cors_allows_the_frontend_origin():
    """Without this the browser blocks every call from localhost:3000 and the frontend
    only ever sees an opaque 'Failed to fetch'."""
    response = client.get("/riders/me", headers={**as_(R1), "Origin": "http://localhost:3000"})
    assert response.headers["access-control-allow-origin"] == "http://localhost:3000"


def test_an_offer_expiry_is_stamped_on_read_not_at_import():
    """A fixed timestamp baked in at module load is stale seconds later, and every UI
    test would then see an expired offer and no card."""
    from datetime import datetime

    first = client.get("/matching/offers/mine", headers=as_(D1)).json()[0]
    assert datetime.fromisoformat(first["expiresAt"].replace("Z", "+00:00")) > mock_backend._now()


def test_reset_restores_the_seed_after_a_mutating_flow():
    offer_id = client.get("/matching/offers/mine", headers=as_(D1)).json()[0]["offerId"]
    assert client.post(f"/matching/offers/{offer_id}/accept", headers=as_(D1)).status_code == 200
    assert client.get("/matching/offers/mine", headers=as_(D1)).json() == []

    assert client.post("/__test__/reset").status_code == 204
    assert len(client.get("/matching/offers/mine", headers=as_(D1)).json()) == 1


def test_login_returns_the_frozen_token_shape():
    body = client.post("/auth/login", json={"email": "nusrat@example.com", "password": mock_backend.PASSWORD}).json()
    assert set(body) >= {"accessToken", "refreshToken", "tokenType", "expiresIn", "userId", "roles"}
    assert body["userId"] == R1
