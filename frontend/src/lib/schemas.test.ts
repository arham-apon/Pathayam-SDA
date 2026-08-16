/**
 * The parse boundary. These tests are the ones that will fail first during integration
 * week, which is the point — a drifted field should name itself here rather than turn
 * into `undefined` five components deep.
 */
import { describe, expect, it } from "vitest";

import {
  citation,
  errorEnvelope,
  money,
  offer,
  page,
  trip,
  tripStatus,
  vehicleType,
} from "./schemas";

const TRIP = {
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

describe("money", () => {
  it.each(["0", "0.0", "0.00", "244.6", "244.60", "1234567.89", "-30.00"])(
    "accepts %s",
    (value) => {
      expect(money.safeParse(value).success).toBe(true);
    },
  );

  it.each(["", "244.600", ".60", "244.", "1,234.50", "BDT 244.60", "NaN"])(
    "rejects %s",
    (value) => {
      expect(money.safeParse(value).success).toBe(false);
    },
  );

  it("rejects a number and says so, because that is the drift it exists to catch", () => {
    const result = money.safeParse(244.6);
    expect(result.success).toBe(false);
    if (!result.success) {
      expect(result.error.issues[0].message).toContain("must be a string");
    }
  });
});

describe("trip", () => {
  it("parses a completed trip", () => {
    expect(trip.parse(TRIP).fare).toBe("244.60");
  });

  it("accepts a null fare, which is every trip that has not been paid", () => {
    expect(trip.parse({ ...TRIP, fare: null, status: "ONGOING" }).fare).toBeNull();
  });

  it("accepts a trip with no driver assigned yet", () => {
    expect(trip.parse({ ...TRIP, driverId: null, status: "PENDING" }).driverId).toBeNull();
  });

  it("accepts a missing driverLocation and a present one", () => {
    expect(trip.parse(TRIP).driverLocation).toBeUndefined();
    expect(
      trip.parse({ ...TRIP, driverLocation: { latitude: 23.7, longitude: 90.4 } }).driverLocation,
    ).toEqual({ latitude: 23.7, longitude: 90.4 });
  });

  it("names the offending field when a fare arrives as a number", () => {
    const result = trip.safeParse({ ...TRIP, fare: 244.6 });
    expect(result.success).toBe(false);
    if (!result.success) expect(result.error.issues[0].path).toEqual(["fare"]);
  });

  it("rejects a status the app has no rendering for", () => {
    expect(trip.safeParse({ ...TRIP, status: "TELEPORTED" }).success).toBe(false);
  });

  it("rejects a trip id that is not a uuid", () => {
    expect(trip.safeParse({ ...TRIP, tripId: "1" }).success).toBe(false);
  });
});

describe("enums", () => {
  it("covers every status the mock backend can produce", () => {
    for (const status of ["PENDING", "MATCHED", "ARRIVED", "ONGOING", "COMPLETED", "PAID",
      "CANCELLED_BY_RIDER", "CANCELLED_BY_DRIVER"]) {
      expect(tripStatus.safeParse(status).success).toBe(true);
    }
  });

  it("covers every vehicle type in the tariff", () => {
    for (const type of ["BIKE", "CNG", "CAR", "PREMIUM"]) {
      expect(vehicleType.safeParse(type).success).toBe(true);
    }
    expect(vehicleType.safeParse("ROCKET").success).toBe(false);
  });
});

describe("page wrapper", () => {
  const paged = page(trip);

  it("parses an empty page", () => {
    expect(
      paged.parse({ content: [], page: 0, size: 10, totalElements: 0, totalPages: 1 }).content,
    ).toEqual([]);
  });

  it("parses a populated page", () => {
    const parsed = paged.parse({
      content: [TRIP], page: 0, size: 10, totalElements: 1, totalPages: 1,
    });
    expect(parsed.totalElements).toBe(1);
  });

  it("fails when one item in the page is malformed, not silently dropping it", () => {
    expect(
      paged.safeParse({
        content: [TRIP, { ...TRIP, fare: 1 }], page: 0, size: 10, totalElements: 2, totalPages: 1,
      }).success,
    ).toBe(false);
  });

  it("fails when the wrapper itself is missing its counters", () => {
    expect(paged.safeParse({ content: [] }).success).toBe(false);
  });
});

describe("assistant and error shapes", () => {
  it("accepts a citation that matched on only one of the two retrieval lists", () => {
    const parsed = citation.parse({
      index: 1, title: "Cancellation Policy", headingPath: "Fees",
      source: "corpus/cancellation-policy.md", snippet: "BDT 30.00 applies…",
      vectorRank: 1, keywordRank: null, fusedScore: 0.0163,
    });
    expect(parsed.keywordRank).toBeNull();
  });

  it("parses the shared error envelope every service returns", () => {
    expect(
      errorEnvelope.parse({
        timestamp: "2026-08-17T10:00:00.000Z", status: 404, error: "NOT_FOUND",
        message: "Conversation not found", path: "/assistant/conversations/x",
        correlationId: "c-1",
      }).error,
    ).toBe("NOT_FOUND");
  });

  it("rejects an envelope whose status arrived as a string", () => {
    expect(
      errorEnvelope.safeParse({
        timestamp: "t", status: "404", error: "NOT_FOUND", message: "m", path: "/p",
        correlationId: "c",
      }).success,
    ).toBe(false);
  });

  it("parses an offer with its countdown", () => {
    expect(
      offer.parse({
        offerId: "cccccccc-0000-4000-8000-000000000001",
        rideRequestId: "bbbbbbbb-0000-4000-8000-000000000006",
        driverId: "44444444-4444-4444-8444-444444444444",
        riderId: "33333333-3333-4333-8333-333333333333",
        vehicleType: "CAR", pickupAddress: "Motijheel", dropoffAddress: "Paltan",
        distanceKm: 2.1, estimatedFare: "114.20", currency: "BDT",
        expiresAt: "2026-08-17T10:00:15.000Z", expiresInSeconds: 15,
      }).expiresInSeconds,
    ).toBe(15);
  });
});
