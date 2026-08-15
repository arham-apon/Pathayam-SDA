import "@testing-library/jest-dom/vitest";

import { afterEach, beforeEach, vi } from "vitest";

import { clearTokens } from "@/lib/auth";

beforeEach(() => {
  window.localStorage.clear();
  clearTokens();
});

afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
});
