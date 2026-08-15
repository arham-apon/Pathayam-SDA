"""Caller identity.

Two modes, chosen by PATHAYAM_SECURITY_MODE:

  dev  — identity from the X-User-Id header, roles from X-User-Roles. Used for all
         development and tests, so no other Pathayam service has to be running.
  jwks — RS256 validation against the identity service's JWKS, cached for five minutes.

The identity produced here is the only thing allowed to scope retrieval and tool calls.
Nothing the model emits ever contributes to it.
"""
from __future__ import annotations

import time
from dataclasses import dataclass, field
from uuid import UUID

import httpx
from fastapi import Request
from jose import jwt
from jose.exceptions import JWTError

from app.config import Settings, get_settings
from app.errors import ApiError

JWKS_CACHE_SECONDS = 300
CLOCK_SKEW_SECONDS = 60

_jwks_cache: dict[str, object] = {"fetched_at": 0.0, "keys": None}


@dataclass(frozen=True)
class Principal:
    user_id: str
    roles: list[str] = field(default_factory=list)
    token: str | None = None  # forwarded to the backend so its own ownership check runs

    def has_role(self, role: str) -> bool:
        return role.upper() in {r.upper() for r in self.roles}


def _bearer(request: Request) -> str | None:
    header = request.headers.get("Authorization", "")
    return header[7:].strip() if header.lower().startswith("bearer ") else None


def _valid_uuid(value: str) -> str:
    try:
        return str(UUID(value))
    except (ValueError, AttributeError, TypeError):
        raise ApiError(401, "X-User-Id must be a UUID") from None


def _dev_principal(request: Request) -> Principal:
    user_id = request.headers.get("X-User-Id")
    if not user_id:
        raise ApiError(401, "X-User-Id header is required in dev security mode")
    roles = [r.strip() for r in request.headers.get("X-User-Roles", "").split(",") if r.strip()]
    return Principal(user_id=_valid_uuid(user_id), roles=roles, token=_bearer(request))


async def fetch_jwks(settings: Settings, *, now: float | None = None) -> dict:
    """Fetch and cache the JWKS. Refetching on every request would put the identity
    service on the hot path of every chat message."""
    now = time.monotonic() if now is None else now
    if _jwks_cache["keys"] is not None and now - float(_jwks_cache["fetched_at"]) < JWKS_CACHE_SECONDS:
        return _jwks_cache["keys"]  # type: ignore[return-value]
    async with httpx.AsyncClient(timeout=5.0) as client:
        response = await client.get(settings.jwks_uri)
        response.raise_for_status()
        _jwks_cache["keys"], _jwks_cache["fetched_at"] = response.json(), now
    return _jwks_cache["keys"]  # type: ignore[return-value]


def reset_jwks_cache() -> None:
    _jwks_cache["keys"], _jwks_cache["fetched_at"] = None, 0.0


def decode_access_token(token: str, jwks: dict, settings: Settings) -> Principal:
    """Validate an RS256 access token. A refresh token presented here is rejected —
    a refresh token is not an authorisation to call anything."""
    try:
        claims = jwt.decode(token, jwks, algorithms=["RS256"], issuer=settings.jwt_issuer,
                            audience=settings.jwt_audience,
                            options={"leeway": CLOCK_SKEW_SECONDS, "verify_at_hash": False})
    except JWTError as exc:
        raise ApiError(401, f"Invalid access token: {exc}") from None
    if claims.get("tokenType") != "access":
        raise ApiError(401, "Token is not an access token")
    subject = claims.get("sub")
    if not subject:
        raise ApiError(401, "Token has no subject")
    return Principal(user_id=_valid_uuid(subject), roles=list(claims.get("roles") or []), token=token)


async def current_principal(request: Request) -> Principal:
    settings = get_settings()
    if settings.pathayam_security_mode == "dev":
        return _dev_principal(request)
    token = _bearer(request)
    if not token:
        raise ApiError(401, "Authorization: Bearer <accessToken> is required")
    try:
        jwks = await fetch_jwks(settings)
    except httpx.HTTPError as exc:
        raise ApiError(503, f"Could not reach the identity service to validate the token: {exc}") from None
    return decode_access_token(token, jwks, settings)


async def require_admin(request: Request) -> Principal:
    principal = await current_principal(request)
    if not principal.has_role("ADMIN"):
        raise ApiError(403, "This endpoint requires the ADMIN role")
    return principal
