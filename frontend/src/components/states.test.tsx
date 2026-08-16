/** The shared loading, empty and error states every list view uses. */
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import { ApiError, SchemaError } from "@/lib/api";

import { EmptyState, ErrorState, Panel, Skeleton, StatusBadge, describeError } from "./states";

describe("describeError", () => {
  it("surfaces a schema error verbatim so the drifted field names itself", () => {
    const message = describeError(new SchemaError("/trips/mine", "fare: expected string"));
    expect(message).toContain("/trips/mine");
    expect(message).toContain("fare: expected string");
  });

  it("turns the 409 on an offer into the thing that actually happened", () => {
    expect(describeError(new ApiError(409, "CONFLICT", "Offer already taken"))).toBe("This offer expired.");
  });

  it("uses the server's message for every other ApiError", () => {
    expect(describeError(new ApiError(404, "NOT_FOUND", "Trip not found"))).toBe("Trip not found");
  });

  it("falls back to the message of a plain Error", () => {
    expect(describeError(new Error("Failed to fetch"))).toBe("Failed to fetch");
  });

  it.each([[undefined], [null], ["a string"], [42], [{}]])(
    "never renders a raw non-Error value (%s)",
    (thrown) => {
      expect(describeError(thrown)).toBe("Something went wrong.");
    },
  );
});

describe("Skeleton", () => {
  it("announces itself as busy so a screen reader does not read an empty list", () => {
    render(<Skeleton />);
    expect(screen.getByLabelText("Loading")).toHaveAttribute("aria-busy", "true");
  });

  it("renders the requested number of rows", () => {
    const { container } = render(<Skeleton rows={5} />);
    expect(container.querySelectorAll(".animate-pulse")).toHaveLength(5);
  });

  it("renders nothing but the wrapper for zero rows", () => {
    const { container } = render(<Skeleton rows={0} />);
    expect(container.querySelectorAll(".animate-pulse")).toHaveLength(0);
  });
});

describe("EmptyState", () => {
  it("shows the title, and the hint only when there is one", () => {
    const { rerender } = render(<EmptyState title="No trips yet" />);
    expect(screen.getByText("No trips yet")).toBeInTheDocument();
    expect(screen.queryByText("Book one to get started")).not.toBeInTheDocument();

    rerender(<EmptyState title="No trips yet" hint="Book one to get started" />);
    expect(screen.getByText("Book one to get started")).toBeInTheDocument();
  });
});

describe("ErrorState", () => {
  it("is an alert so the failure is announced, not just drawn", () => {
    render(<ErrorState error={new ApiError(500, "INTERNAL_ERROR", "Server exploded")} />);
    expect(screen.getByRole("alert")).toHaveTextContent("Server exploded");
  });

  it("offers a retry only when the caller can retry", async () => {
    const onRetry = vi.fn();
    const { rerender } = render(<ErrorState error={new Error("nope")} />);
    expect(screen.queryByRole("button", { name: "Try again" })).not.toBeInTheDocument();

    rerender(<ErrorState error={new Error("nope")} onRetry={onRetry} />);
    await userEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(onRetry).toHaveBeenCalledOnce();
  });
});

describe("Panel", () => {
  it("renders its title as a heading and shows the action when given one", () => {
    render(
      <Panel title="Recent trips" action={<button type="button">Refresh</button>}>
        <p>body</p>
      </Panel>,
    );
    expect(screen.getByRole("heading", { name: "Recent trips" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Refresh" })).toBeInTheDocument();
    expect(screen.getByText("body")).toBeInTheDocument();
  });
});

describe("StatusBadge", () => {
  it.each([
    ["PAID", "emerald"],
    ["COMPLETED", "emerald"],
    ["CANCELLED_BY_RIDER", "rose"],
    ["CANCELLED_BY_DRIVER", "rose"],
    ["ONGOING", "sky"],
    ["MATCHED", "slate"],
    ["PENDING", "slate"],
  ])("tones %s as %s", (status, tone) => {
    render(<StatusBadge status={status} />);
    expect(screen.getByText(status).className).toContain(tone);
  });

  it("renders an unknown status rather than dropping it", () => {
    render(<StatusBadge status="SOMETHING_NEW" />);
    expect(screen.getByText("SOMETHING_NEW")).toBeInTheDocument();
  });
});
