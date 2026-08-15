import { describe, expect, it } from "vitest";

import { backoffDelay } from "./ws";

describe("reconnect backoff (D41)", () => {
  it("doubles from one second", () => {
    expect(backoffDelay(0)).toBe(1_000);
    expect(backoffDelay(1)).toBe(2_000);
    expect(backoffDelay(2)).toBe(4_000);
    expect(backoffDelay(3)).toBe(8_000);
  });

  it("is capped at thirty seconds however long the outage lasts", () => {
    expect(backoffDelay(5)).toBe(30_000);
    expect(backoffDelay(50)).toBe(30_000);
  });

  it("never returns zero, which would be a hot reconnect loop", () => {
    for (let attempt = 0; attempt < 20; attempt += 1) {
      expect(backoffDelay(attempt)).toBeGreaterThanOrEqual(1_000);
    }
  });
});
