import { beforeEach, describe, expect, it, vi } from "vitest";
import { z } from "zod";

import { ApiError, SchemaError, api } from "./api";
import { getAccessToken, onSessionExpired, setTokens } from "./auth";
import { trip } from "./schemas";

const OK_TRIP = {
  tripId: "aaaaaaaa-0000-4000-8000-000000000001",
  rideRequestId: "bbbbbbbb-0000-4000-8000-000000000001",
  riderId: "11111111-1111-4111-8111-111111111111",
  driverId: "44444444-4444-4444-8444-444444444444",
  status: "PAID",
  vehicleType: "CAR",
  pickupAddress: "Gulshan 2 Circle",
  pickupLatitude: 23.78,
  pickupLongitude: 90.4,
  dropoffAddress: "Banani 11",
  dropoffLatitude: 23.75,
  dropoffLongitude: 90.39,
  distanceKm: 6.4,
  durationMinutes: 22,
  currency: "BDT",
  fare: "244.60",
  estimatedFare: "244.60",
  requestedAt: "2026-08-01T10:00:00.000Z",
  acceptedAt: null,
  arrivedAt: null,
  startedAt: null,
  completedAt: null,
  cancelledAt: null,
  riderRating: null,
  driverRating: null,
};

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

function envelope(status: number, error: string): unknown {
  return {
    timestamp: "2026-08-14T10:15:30.123Z",
    status,
    error,
    message: `${error} happened`,
    path: "/trips/x",
    correlationId: "0f1a2b3c-4d5e-6f70-8192-a3b4c5d6e7f8",
  };
}

const NEW_SESSION = {
  accessToken: "access-2",
  refreshToken: "refresh-2",
  tokenType: "Bearer",
  expiresIn: 900,
  userId: "11111111-1111-4111-8111-111111111111",
  roles: ["RIDER"],
};

beforeEach(() => {
  setTokens("access-1", "refresh-1", { userId: NEW_SESSION.userId, roles: ["RIDER"] });
});

describe("token refresh", () => {
  it("D37: a 401 triggers one refresh and one replay, and does not loop", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse(envelope(401, "UNAUTHORIZED"), 401))
      .mockResolvedValueOnce(jsonResponse(NEW_SESSION))
      .mockResolvedValueOnce(jsonResponse(OK_TRIP));
    vi.stubGlobal("fetch", fetchMock);

    const result = await api.get("/trips/x", trip);

    expect(result.fare).toBe("244.60");
    expect(fetchMock).toHaveBeenCalledTimes(3); // original, refresh, replay
    expect(fetchMock.mock.calls[1][0]).toContain("/auth/refresh");
    expect(getAccessToken()).toBe("access-2");
  });

  it("D38: when the refresh itself 401s the session ends immediately", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse(envelope(401, "UNAUTHORIZED"), 401))
      .mockResolvedValueOnce(jsonResponse(envelope(401, "UNAUTHORIZED"), 401));
    vi.stubGlobal("fetch", fetchMock);

    const expired = vi.fn();
    onSessionExpired(expired);

    await expect(api.get("/trips/x", trip)).rejects.toBeInstanceOf(ApiError);

    // Two calls only: the original and the failed refresh. A third would be the loop.
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(expired).toHaveBeenCalledTimes(1);
    expect(getAccessToken()).toBeNull();
    expect(window.localStorage.getItem("pathayam.refreshToken")).toBeNull();
    onSessionExpired(null);
  });

  it("does not attempt a refresh when there is no refresh token", async () => {
    window.localStorage.clear();
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse(envelope(401, "UNAUTHORIZED"), 401));
    vi.stubGlobal("fetch", fetchMock);
    onSessionExpired(vi.fn());

    await expect(api.get("/trips/x", trip)).rejects.toBeInstanceOf(ApiError);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    onSessionExpired(null);
  });
});

describe("error envelope", () => {
  it("turns the contract envelope into a typed ApiError", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(jsonResponse(envelope(409, "CONFLICT"), 409)));
    await expect(api.post("/matching/offers/x/accept", {})).rejects.toMatchObject({
      status: 409,
      code: "CONFLICT",
      correlationId: "0f1a2b3c-4d5e-6f70-8192-a3b4c5d6e7f8",
    });
  });

  it("still produces an ApiError when the body is not the envelope", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response("<html>502</html>", { status: 502 })));
    await expect(api.get("/trips/x", trip)).rejects.toBeInstanceOf(ApiError);
  });
});

describe("schema boundary", () => {
  it("D47: an unexpected field type fails at the boundary with a clear message", async () => {
    // The classic drift: a service starts sending fare as a number.
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(jsonResponse({ ...OK_TRIP, fare: 244.6 })));
    const failure = await api.get("/trips/x", trip).catch((error: unknown) => error);
    expect(failure).toBeInstanceOf(SchemaError);
    expect((failure as SchemaError).message).toContain("fare");
    expect((failure as SchemaError).message).toContain("/trips/x");
  });

  it("D47: a missing required field is caught too", async () => {
    const { tripId: _dropped, ...withoutId } = OK_TRIP;
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(jsonResponse(withoutId)));
    await expect(api.get("/trips/x", trip)).rejects.toBeInstanceOf(SchemaError);
  });

  it("an unknown extra field is tolerated — additive changes must not break the app", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(jsonResponse({ ...OK_TRIP, loyaltyPoints: 12 })));
    await expect(api.get("/trips/x", trip)).resolves.toMatchObject({ tripId: OK_TRIP.tripId });
  });
});

describe("requests", () => {
  it("sends the caller's credentials", async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse(OK_TRIP));
    vi.stubGlobal("fetch", fetchMock);
    await api.get("/trips/x", trip);
    const headers = fetchMock.mock.calls[0][1].headers as Record<string, string>;
    expect(headers.Authorization).toBe("Bearer access-1");
    expect(headers["X-User-Id"]).toBe(NEW_SESSION.userId);
  });

  it("treats 204 as an empty success", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(null, { status: 204 })));
    await expect(api.post("/notifications/x/read", {})).resolves.toBeUndefined();
  });

  it("returns the payload unparsed when no schema is supplied", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(jsonResponse({ anything: true })));
    await expect(api.post("/trips/x/arrive", {}, z.object({ anything: z.boolean() })))
      .resolves.toEqual({ anything: true });
  });
});
