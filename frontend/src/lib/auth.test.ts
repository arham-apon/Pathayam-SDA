/**
 * The token store. The rules worth pinning: the access token never touches
 * localStorage, the refresh token survives a reload, and a corrupted stored session
 * logs the user out rather than throwing on every render.
 */
import { describe, expect, it, vi } from "vitest";

import {
  clearTokens,
  getAccessToken,
  getRefreshToken,
  getSession,
  onSessionExpired,
  sessionExpired,
  setTokens,
} from "./auth";

const SESSION = { userId: "11111111-1111-4111-8111-111111111111", roles: ["RIDER"] };

describe("token store", () => {
  it("keeps the access token in memory and never writes it to localStorage", () => {
    setTokens("access-abc", "refresh-xyz", SESSION);
    expect(getAccessToken()).toBe("access-abc");
    expect(JSON.stringify(window.localStorage)).not.toContain("access-abc");
  });

  it("mirrors the refresh token so a reload does not sign the user out", () => {
    setTokens("access-abc", "refresh-xyz", SESSION);
    expect(getRefreshToken()).toBe("refresh-xyz");
    expect(window.localStorage.getItem("pathayam.refreshToken")).toBe("refresh-xyz");
  });

  it("returns null for both tokens before a sign-in", () => {
    expect(getAccessToken()).toBeNull();
    expect(getRefreshToken()).toBeNull();
    expect(getSession()).toBeNull();
  });

  it("rebuilds the session from localStorage when the in-memory copy is gone", () => {
    window.localStorage.setItem("pathayam.user", JSON.stringify(SESSION));
    expect(getSession()).toEqual(SESSION);
  });

  it("treats a corrupted stored session as no session instead of throwing", () => {
    window.localStorage.setItem("pathayam.user", "{not json");
    expect(getSession()).toBeNull();
  });

  it("clears both stores on logout", () => {
    setTokens("access-abc", "refresh-xyz", SESSION);
    clearTokens();
    expect(getAccessToken()).toBeNull();
    expect(getRefreshToken()).toBeNull();
    expect(getSession()).toBeNull();
    expect(window.localStorage.getItem("pathayam.user")).toBeNull();
  });

  it("clearing twice is harmless", () => {
    clearTokens();
    expect(() => clearTokens()).not.toThrow();
  });

  it("a later sign-in replaces the earlier session rather than merging it", () => {
    setTokens("a1", "r1", SESSION);
    const driver = { userId: "44444444-4444-4444-8444-444444444444", roles: ["DRIVER"] };
    setTokens("a2", "r2", driver);
    expect(getSession()).toEqual(driver);
    expect(getAccessToken()).toBe("a2");
  });
});

describe("session expiry", () => {
  it("clears the tokens and calls the registered handler", () => {
    const handler = vi.fn();
    setTokens("access-abc", "refresh-xyz", SESSION);
    onSessionExpired(handler);
    sessionExpired();
    expect(handler).toHaveBeenCalledOnce();
    expect(getAccessToken()).toBeNull();
    onSessionExpired(null);
  });

  it("still clears the tokens when no handler is registered", () => {
    setTokens("access-abc", "refresh-xyz", SESSION);
    onSessionExpired(null);
    expect(() => sessionExpired()).not.toThrow();
    expect(getRefreshToken()).toBeNull();
  });

  it("registering a handler replaces the previous one, so one expiry is one redirect", () => {
    const first = vi.fn();
    const second = vi.fn();
    onSessionExpired(first);
    onSessionExpired(second);
    sessionExpired();
    expect(first).not.toHaveBeenCalled();
    expect(second).toHaveBeenCalledOnce();
    onSessionExpired(null);
  });
});
