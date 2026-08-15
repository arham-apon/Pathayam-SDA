import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { act } from "react";
import { describe, expect, it, vi } from "vitest";

import { ApiError } from "@/lib/api";
import type { Offer } from "@/lib/schemas";

import { OfferCard, secondsLeft } from "./OfferCard";

function offerExpiringIn(seconds: number): Offer {
  return {
    offerId: "cccccccc-0000-4000-8000-000000000001",
    rideRequestId: "bbbbbbbb-0000-4000-8000-000000000006",
    driverId: "44444444-4444-4444-8444-444444444444",
    riderId: "33333333-3333-4333-8333-333333333333",
    vehicleType: "CAR",
    pickupAddress: "Motijheel Shapla Chattar",
    dropoffAddress: "Paltan",
    distanceKm: 2.1,
    estimatedFare: "114.20",
    currency: "BDT",
    expiresAt: new Date(Date.now() + seconds * 1000).toISOString(),
    expiresInSeconds: seconds,
  };
}

describe("secondsLeft", () => {
  it("counts down from an absolute expiry, not a local tick count", () => {
    const at = "2026-08-15T10:00:15.000Z";
    expect(secondsLeft(at, Date.parse("2026-08-15T10:00:00.000Z"))).toBe(15);
    expect(secondsLeft(at, Date.parse("2026-08-15T10:00:14.500Z"))).toBe(1);
    expect(secondsLeft(at, Date.parse("2026-08-15T10:00:20.000Z"))).toBe(0);
  });

  it("never goes negative and survives a malformed timestamp", () => {
    expect(secondsLeft("2020-01-01T00:00:00.000Z")).toBe(0);
    expect(secondsLeft("not a date")).toBe(0);
  });
});

describe("OfferCard", () => {
  it("shows the fare formatted as money, never a raw float", () => {
    render(<OfferCard offer={offerExpiringIn(15)} onAccept={vi.fn()} onReject={vi.fn()} />);
    expect(screen.getByText("BDT 114.20")).toBeInTheDocument();
  });

  it("D39: the card disappears and accept stops firing once the countdown reaches zero", () => {
    vi.useFakeTimers();
    const onAccept = vi.fn();
    const onExpire = vi.fn();
    render(<OfferCard offer={offerExpiringIn(2)} onAccept={onAccept} onReject={vi.fn()} onExpire={onExpire} />);

    expect(screen.getByRole("timer")).toBeInTheDocument();
    act(() => {
      vi.advanceTimersByTime(2500);
    });

    expect(screen.queryByRole("timer")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /accept/i })).not.toBeInTheDocument();
    expect(onExpire).toHaveBeenCalledWith("cccccccc-0000-4000-8000-000000000001");
    expect(onAccept).not.toHaveBeenCalled();
  });

  it("D40: a 409 from the server reads as 'This offer expired', not a raw error dump", () => {
    render(
      <OfferCard
        offer={offerExpiringIn(15)}
        onAccept={vi.fn()}
        onReject={vi.fn()}
        error={new ApiError(409, "CONFLICT", "offer_already_taken")}
      />,
    );
    const alert = screen.getByRole("alert");
    expect(alert).toHaveTextContent("This offer expired.");
    expect(alert).not.toHaveTextContent("offer_already_taken");
  });

  it("accept and reject report the offer id", async () => {
    const user = userEvent.setup();
    const onAccept = vi.fn();
    const onReject = vi.fn();
    render(<OfferCard offer={offerExpiringIn(15)} onAccept={onAccept} onReject={onReject} />);

    await user.click(screen.getByRole("button", { name: /accept/i }));
    await user.click(screen.getByRole("button", { name: /reject/i }));

    expect(onAccept).toHaveBeenCalledWith("cccccccc-0000-4000-8000-000000000001");
    expect(onReject).toHaveBeenCalledWith("cccccccc-0000-4000-8000-000000000001");
  });

  it("disables the buttons while a request is in flight", () => {
    render(<OfferCard offer={offerExpiringIn(15)} onAccept={vi.fn()} onReject={vi.fn()} pending />);
    expect(screen.getByRole("button", { name: /accepting/i })).toBeDisabled();
    expect(screen.getByRole("button", { name: /reject/i })).toBeDisabled();
  });
});
