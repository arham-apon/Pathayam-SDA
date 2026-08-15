"""Per-user token bucket.

The gateway rate-limits too, but the RAG service is the expensive one — a chat
request costs a retrieval, an embedding and a model call, so it gets its own
limit keyed on the authenticated user rather than the connection.
"""
from __future__ import annotations

import threading
import time
from dataclasses import dataclass


@dataclass
class _Bucket:
    tokens: float
    updated_at: float


class RateLimiter:
    """`capacity` requests available at once, refilling to full over a minute."""

    def __init__(self, per_minute: int):
        self.capacity = float(per_minute)
        self.refill_per_second = per_minute / 60.0
        self._buckets: dict[str, _Bucket] = {}
        self._lock = threading.Lock()

    def allow(self, key: str, *, now: float | None = None) -> bool:
        now = time.monotonic() if now is None else now
        with self._lock:
            bucket = self._buckets.get(key)
            if bucket is None:
                self._buckets[key] = _Bucket(tokens=self.capacity - 1, updated_at=now)
                return True
            bucket.tokens = min(self.capacity,
                                bucket.tokens + (now - bucket.updated_at) * self.refill_per_second)
            bucket.updated_at = now
            if bucket.tokens < 1:
                return False
            bucket.tokens -= 1
            return True

    def reset(self) -> None:
        with self._lock:
            self._buckets.clear()
