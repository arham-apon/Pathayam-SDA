import { describe, expect, it } from "vitest";

import { formatDistance, formatMoney, sumMoney } from "./money";

describe("money formatting (D36)", () => {
  it("renders a fare string as BDT with two decimals", () => {
    expect(formatMoney("244.60")).toBe("BDT 244.60");
    expect(formatMoney("80.00")).toBe("BDT 80.00");
    expect(formatMoney("1234.50")).toBe("BDT 1,234.50");
  });

  it("never leaks a float artefact into the rendered string", () => {
    // "244.60" through a JS float and back is where 244.6000000000001 comes from.
    for (const amount of ["244.60", "0.10", "0.20", "0.30", "1.10", "99.99", "244.6"]) {
      const rendered = formatMoney(amount);
      expect(rendered).not.toMatch(/\d{5,}/);
      expect(rendered).toMatch(/^BDT [\d,]+\.\d{2}$/);
    }
  });

  it("uses a plain space so the DOM text is what a reader would type", () => {
    expect(formatMoney("244.60")).not.toContain(" ");
  });

  it("shows a dash rather than NaN for a missing fare", () => {
    expect(formatMoney(null)).toBe("—");
    expect(formatMoney(undefined)).toBe("—");
    expect(formatMoney("")).toBe("—");
  });

  it("passes through a value it cannot parse instead of printing NaN", () => {
    expect(formatMoney("not-money")).toBe("not-money");
  });

  it("adds money in paisa so the total is exact", () => {
    // 0.1 + 0.2 in floats is 0.30000000000000004.
    expect(sumMoney(["0.10", "0.20"])).toBe("0.30");
    expect(sumMoney(["244.60", "187.84", "74.60"])).toBe("507.04");
    expect(sumMoney([])).toBe("0.00");
  });

  it("formats distance with one decimal", () => {
    expect(formatDistance(6.42)).toBe("6.4 km");
    expect(formatDistance(null)).toBe("—");
  });
});
