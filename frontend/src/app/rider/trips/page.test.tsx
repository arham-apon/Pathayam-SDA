import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";

import { setTokens } from "@/lib/auth";

import RiderTripsPage from "./page";

const replace = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn() }),
  usePathname: () => "/rider/trips",
}));

const RIDER = "11111111-1111-4111-8111-111111111111";

const TRIP = {
  tripId: "aaaaaaaa-0000-4000-8000-000000000001",
  rideRequestId: "bbbbbbbb-0000-4000-8000-000000000001",
  riderId: RIDER,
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
  driverRating: 5,
};

function respond(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

function renderPage() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <RiderTripsPage />
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  setTokens("access-1", "refresh-1", { userId: RIDER, roles: ["RIDER"] });
});

describe("rider trip history", () => {
  it("shows a loading skeleton before the data arrives", () => {
    vi.stubGlobal("fetch", vi.fn(() => new Promise(() => {})));
    renderPage();
    expect(screen.getByLabelText("Loading")).toBeInTheDocument();
  });

  it("D46: an empty history shows an empty state, not a blank page", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(respond({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 1 })),
    );
    renderPage();

    expect(await screen.findByText("No trips yet")).toBeInTheDocument();
    expect(screen.getByText(/completed rides will appear here/i)).toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
  });

  it("renders fares as formatted money", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(respond({ content: [TRIP], page: 0, size: 20, totalElements: 1, totalPages: 1 })),
    );
    renderPage();

    expect(await screen.findByRole("table")).toBeInTheDocument();
    expect(screen.getByText("BDT 244.60")).toBeInTheDocument();
    expect(screen.getByText("6.4 km")).toBeInTheDocument();
    expect(screen.getByText("PAID")).toBeInTheDocument();
  });

  it("shows an error state with a retry when the request fails", async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      respond(
        {
          timestamp: "2026-08-14T10:15:30.123Z",
          status: 500,
          error: "INTERNAL_ERROR",
          message: "Injected failure scenario",
          path: "/riders/me/trips",
          correlationId: "0f1a2b3c-4d5e-6f70-8192-a3b4c5d6e7f8",
        },
        500,
      ),
    );
    vi.stubGlobal("fetch", fetchMock);
    renderPage();

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Injected failure scenario");

    const callsBefore = fetchMock.mock.calls.length;
    await userEvent.click(screen.getByRole("button", { name: /try again/i }));
    await waitFor(() => expect(fetchMock.mock.calls.length).toBeGreaterThan(callsBefore));
  });

  it("D47: a fare that arrives as a number is caught at the boundary", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        respond({ content: [{ ...TRIP, fare: 244.6 }], page: 0, size: 20, totalElements: 1, totalPages: 1 }),
      ),
    );
    renderPage();

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(/money must be a string/i);
    expect(alert).toHaveTextContent("fare");
  });
});
