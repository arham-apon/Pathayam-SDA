"""The shared Pathayam error envelope.

FastAPI's default 422 body is `{"detail": [...]}`, which is a different shape from what
every Java service in the platform returns. The frontend has one error handler, so the
422 handler here is overridden to produce the same envelope as everything else.
"""
from __future__ import annotations

from datetime import datetime, timezone
from uuid import uuid4

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

STATUS_NAMES = {
    400: "VALIDATION_ERROR", 401: "UNAUTHORIZED", 403: "FORBIDDEN", 404: "NOT_FOUND",
    409: "CONFLICT", 429: "RATE_LIMITED", 500: "INTERNAL_ERROR", 503: "UPSTREAM_UNAVAILABLE",
}


class ApiError(Exception):
    """Raised anywhere in the service to produce a contract-shaped error response."""

    def __init__(self, status: int, message: str, error: str | None = None):
        super().__init__(message)
        self.status = status
        self.message = message
        self.error = error or STATUS_NAMES.get(status, "ERROR")


def envelope(status: int, error: str, message: str, path: str, correlation_id: str | None = None) -> dict:
    return {
        "timestamp": datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z"),
        "status": status,
        "error": error,
        "message": message,
        "path": path,
        "correlationId": correlation_id or str(uuid4()),
    }


def _correlation_id(request: Request) -> str:
    return request.headers.get("X-Correlation-Id") or str(uuid4())


def error_response(request: Request, status: int, error: str, message: str) -> JSONResponse:
    return JSONResponse(status_code=status,
                        content=envelope(status, error, message, request.url.path, _correlation_id(request)))


def _first_validation_message(exc: RequestValidationError) -> str:
    """Flatten pydantic's error list into the one-line message the contract expects."""
    for error in exc.errors():
        location = ".".join(str(part) for part in error.get("loc", ()) if part != "body")
        return f"{location} {error.get('msg', 'is invalid')}".strip()
    return "Request body is invalid"


def install_error_handlers(app: FastAPI) -> None:
    @app.exception_handler(ApiError)
    async def _api_error(request: Request, exc: ApiError) -> JSONResponse:
        return error_response(request, exc.status, exc.error, exc.message)

    @app.exception_handler(RequestValidationError)
    async def _validation_error(request: Request, exc: RequestValidationError) -> JSONResponse:
        return error_response(request, 400, "VALIDATION_ERROR", _first_validation_message(exc))

    @app.exception_handler(StarletteHTTPException)
    async def _http_error(request: Request, exc: StarletteHTTPException) -> JSONResponse:
        name = STATUS_NAMES.get(exc.status_code, "ERROR")
        return error_response(request, exc.status_code, name, str(exc.detail))

    @app.exception_handler(Exception)
    async def _unhandled(request: Request, exc: Exception) -> JSONResponse:
        return error_response(request, 500, "INTERNAL_ERROR", "An unexpected error occurred")
