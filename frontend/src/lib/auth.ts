/**
 * Token store.
 *
 * The access token lives in memory; only the refresh token is mirrored to
 * localStorage so a page reload does not log the user out. localStorage is readable
 * by any script on the origin, so this is a demo-grade choice — the production answer
 * is an httpOnly, SameSite=Strict cookie set by the gateway. This is called out in the
 * report rather than hidden here.
 */
const REFRESH_KEY = "pathayam.refreshToken";
const USER_KEY = "pathayam.user";

export type Session = { userId: string; roles: string[] };

let accessToken: string | null = null;
let session: Session | null = null;
let onExpired: (() => void) | null = null;

export function setTokens(access: string, refresh: string, next: Session): void {
  accessToken = access;
  session = next;
  if (typeof window !== "undefined") {
    window.localStorage.setItem(REFRESH_KEY, refresh);
    window.localStorage.setItem(USER_KEY, JSON.stringify(next));
  }
}

export function getAccessToken(): string | null {
  return accessToken;
}

export function getRefreshToken(): string | null {
  return typeof window === "undefined" ? null : window.localStorage.getItem(REFRESH_KEY);
}

export function getSession(): Session | null {
  if (session) return session;
  if (typeof window === "undefined") return null;
  const raw = window.localStorage.getItem(USER_KEY);
  if (!raw) return null;
  try {
    session = JSON.parse(raw) as Session;
    return session;
  } catch {
    return null;
  }
}

export function clearTokens(): void {
  accessToken = null;
  session = null;
  if (typeof window !== "undefined") {
    window.localStorage.removeItem(REFRESH_KEY);
    window.localStorage.removeItem(USER_KEY);
  }
}

/** The app registers a redirect here so `api.ts` never has to import the router. */
export function onSessionExpired(handler: (() => void) | null): void {
  onExpired = handler;
}

export function sessionExpired(): void {
  clearTokens();
  onExpired?.();
}
