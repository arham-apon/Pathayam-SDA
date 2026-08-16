/**
 * The single HTTP boundary.
 *
 * NEXT_PUBLIC_API_BASE is the entire switch between the mock (8090) and the API
 * gateway (8080). No other module builds a base URL.
 *
 * A 401 triggers exactly one refresh attempt and one replay. If the refresh itself
 * 401s the tokens are cleared and the app redirects — that guard is what stops the
 * refresh loop where every replay 401s and refreshes again forever.
 */
import { z } from "zod";

import { clearTokens, getAccessToken, getRefreshToken, getSession, sessionExpired, setTokens } from "./auth";
import { errorEnvelope, loginResponse } from "./schemas";

export const API_BASE = process.env.NEXT_PUBLIC_API_BASE ?? "http://localhost:8090";

/**
 * The assistant lives behind the same gateway after integration, so this defaults to
 * API_BASE and nothing has to change then. Running Package D on its own, the mock
 * backend has no /assistant routes at all — point this at the RAG service (:8000)
 * instead, or the chat drawer 404s with no way to tell why.
 */
export const ASSISTANT_BASE = process.env.NEXT_PUBLIC_ASSISTANT_BASE || API_BASE;

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly correlationId?: string,
  ) {
    super(message);
    this.name = "ApiError";
  }
}

export class SchemaError extends Error {
  constructor(readonly path: string, readonly issues: string) {
    super(`${path} returned data the app does not understand: ${issues}`);
    this.name = "SchemaError";
  }
}

type Options<T extends z.ZodTypeAny> = {
  method?: "GET" | "POST" | "PATCH" | "PUT" | "DELETE";
  body?: unknown;
  schema?: T;
  signal?: AbortSignal;
  /** Set for the refresh call itself, so a failing refresh can never refresh again. */
  skipRefresh?: boolean;
};

function authHeaders(): Record<string, string> {
  const token = getAccessToken();
  const session = getSession();
  return {
    ...(token ? { Authorization: `Bearer ${token}` } : {}),
    // The dev-mode identity headers. A jwks-mode gateway derives identity from the
    // token and ignores these; the mock backend needs them.
    ...(session ? { "X-User-Id": session.userId, "X-User-Roles": session.roles.join(",") } : {}),
  };
}

async function toApiError(response: Response, path: string): Promise<ApiError> {
  let body: unknown;
  try {
    body = await response.json();
  } catch {
    return new ApiError(response.status, "UNKNOWN", response.statusText || "Request failed");
  }
  const parsed = errorEnvelope.safeParse(body);
  return parsed.success
    ? new ApiError(parsed.data.status, parsed.data.error, parsed.data.message, parsed.data.correlationId)
    : new ApiError(response.status, "UNKNOWN", `Request to ${path} failed`);
}

/** Returns true when a fresh access token was obtained. */
async function refreshAccessToken(): Promise<boolean> {
  const refreshToken = getRefreshToken();
  if (!refreshToken) return false;
  try {
    const refreshed = await request("/auth/refresh", {
      method: "POST",
      body: { refreshToken },
      schema: loginResponse,
      skipRefresh: true,
    });
    setTokens(refreshed.accessToken, refreshed.refreshToken, {
      userId: refreshed.userId,
      roles: refreshed.roles,
    });
    return true;
  } catch {
    return false;
  }
}

async function request<T extends z.ZodTypeAny>(
  path: string,
  options: Options<T> = {},
): Promise<T extends z.ZodTypeAny ? z.infer<T> : unknown> {
  const { method = "GET", body, schema, signal, skipRefresh } = options;
  const send = () =>
    fetch(`${API_BASE}${path}`, {
      method,
      signal,
      headers: {
        Accept: "application/json",
        ...(body === undefined ? {} : { "Content-Type": "application/json" }),
        ...authHeaders(),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });

  let response = await send();

  if (response.status === 401 && !skipRefresh) {
    if (await refreshAccessToken()) {
      response = await send();
    }
    if (response.status === 401) {
      // Either the refresh failed or the replay is still unauthorised. Clear and
      // redirect rather than trying again.
      sessionExpired();
      throw await toApiError(response, path);
    }
  }

  if (!response.ok) throw await toApiError(response, path);
  if (response.status === 204) return undefined as never;

  const payload = await response.json();
  if (!schema) return payload as never;
  const parsed = schema.safeParse(payload);
  if (!parsed.success) {
    throw new SchemaError(path, parsed.error.issues.map((i) => `${i.path.join(".")}: ${i.message}`).join("; "));
  }
  return parsed.data as never;
}

export const api = {
  get: <T extends z.ZodTypeAny>(path: string, schema: T, signal?: AbortSignal) =>
    request(path, { schema, signal }),
  post: <T extends z.ZodTypeAny>(path: string, body: unknown, schema?: T, signal?: AbortSignal) =>
    request(path, { method: "POST", body, schema, signal }),
  patch: <T extends z.ZodTypeAny>(path: string, body: unknown, schema?: T) =>
    request(path, { method: "PATCH", body, schema }),
  delete: (path: string) => request(path, { method: "DELETE" }),
  logout: () => clearTokens(),
};

export { request as rawRequest };
