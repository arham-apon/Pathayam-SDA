"""LLM provider selection, and a Groq adapter for the Anthropic client surface.

The service is written against the Anthropic Messages API. Groq only speaks the OpenAI
chat-completions shape, so the translation lives here rather than in generation.py — the
generator keeps talking to exactly one client contract, which is the slice below:

    client.messages.create(**request) -> object with .content, .stop_reason, .usage
    client.messages.stream(**request) -> async context manager with .text_stream
                                         (an async iterator of str) and .get_final_message()

`request` is whatever `generation.build_request` produced, so the Anthropic-only keys
(`system` as a block list, `thinking`, `output_config`, `cache_control`) are translated or
dropped here. `model` is dropped too: the Anthropic model id means nothing to Groq, so the
adapter substitutes its own configured model.
"""
from __future__ import annotations

import json
from dataclasses import dataclass, field
from typing import Any

import anyio
import httpx

from app.config import get_settings

# A per-key token-per-minute ceiling is the one failure that shows up under demo load:
# a handful of chat turns is enough to hit it. Retried rather than surfaced, because the
# next key or a short pause clears it.
RETRYABLE_STATUS = frozenset({408, 429, 500, 502, 503, 504})

# Groq answers 400 when the model emits a tool call it cannot parse, or invents a tool
# name that was not offered, rather than returning the malformed call. Sampling is what
# produced it, so the same request usually succeeds on the next attempt — a retry is the
# whole fix. Three separate wordings, because the message differs by failure mode.
TOOL_FAILURE_MARKERS = ("tool_use_failed", "Failed to call a function",
                        "tool call validation failed")


def is_retryable(status: int, body: str) -> bool:
    return status in RETRYABLE_STATUS or (
        status == 400 and any(marker in body for marker in TOOL_FAILURE_MARKERS))

# OpenAI finish_reason -> Anthropic stop_reason. generation.py branches on "refusal" and
# "tool_use" by name, so the mapping has to be exact rather than approximate.
FINISH_REASONS = {"stop": "end_turn", "tool_calls": "tool_use", "function_call": "tool_use",
                  "length": "max_tokens", "content_filter": "refusal"}


@dataclass
class TextBlock:
    text: str
    type: str = "text"


@dataclass
class ToolUseBlock:
    id: str
    name: str
    input: dict[str, Any]
    type: str = "tool_use"


@dataclass
class Usage:
    input_tokens: int = 0
    output_tokens: int = 0
    cache_read_input_tokens: int = 0  # Groq does not report prompt caching


@dataclass
class Message:
    content: list[Any] = field(default_factory=list)
    stop_reason: str = "end_turn"
    usage: Usage = field(default_factory=Usage)


# --------------------------------------------------------------------------- request

def system_text(system: Any) -> str:
    """The system prompt arrives as Anthropic content blocks carrying a cache breakpoint.
    Groq takes a plain string, and the breakpoint simply has no effect there."""
    if isinstance(system, str):
        return system
    return "\n\n".join(block["text"] for block in system or [] if block.get("type") == "text")


def convert_tools(tools: Any) -> list[dict[str, Any]]:
    return [{"type": "function",
             "function": {"name": tool["name"], "description": tool.get("description", ""),
                          "parameters": tool["input_schema"]}}
            for tool in tools or []]


def _arguments_of(block: Any) -> str:
    return json.dumps(getattr(block, "input", None) or {})


def _text_content(content: Any) -> str:
    return "".join(block.text for block in content if getattr(block, "type", None) == "text")


def _tool_result_text(value: Any) -> str:
    return value if isinstance(value, str) else json.dumps(value)


def convert_messages(messages: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Anthropic keeps a whole turn in one message; OpenAI splits it. An assistant turn
    with tool_use blocks becomes one assistant message with `tool_calls`, and the user
    message full of tool_result blocks becomes one `role: tool` message per result."""
    converted: list[dict[str, Any]] = []
    for message in messages:
        content = message["content"]
        if isinstance(content, str):
            converted.append({"role": message["role"], "content": content})
            continue

        results = [b for b in content if isinstance(b, dict) and b.get("type") == "tool_result"]
        if results:
            converted.extend({"role": "tool", "tool_call_id": b["tool_use_id"],
                              "content": _tool_result_text(b.get("content"))} for b in results)
            continue

        entry: dict[str, Any] = {"role": message["role"], "content": _text_content(content)}
        calls = [{"id": b.id, "type": "function",
                  "function": {"name": b.name, "arguments": _arguments_of(b)}}
                 for b in content if getattr(b, "type", None) == "tool_use"]
        if calls:
            entry["tool_calls"] = calls
        converted.append(entry)
    return converted


# --------------------------------------------------------------------------- response

def _parse_arguments(raw: Any) -> dict[str, Any]:
    """A model can emit malformed JSON here. An unparseable argument string becomes an
    empty input, which the tool handler rejects as a bad request — a 500 would take the
    whole chat turn down instead."""
    if isinstance(raw, dict):
        return raw
    try:
        parsed = json.loads(raw or "{}")
    except (TypeError, ValueError):
        return {}
    return parsed if isinstance(parsed, dict) else {}


def _blocks(text: str | None, tool_calls: Any) -> list[Any]:
    blocks: list[Any] = [TextBlock(text=text)] if text else []
    blocks.extend(ToolUseBlock(id=call.get("id") or "", name=(call.get("function") or {}).get("name", ""),
                               input=_parse_arguments((call.get("function") or {}).get("arguments")))
                  for call in tool_calls or [])
    return blocks


def _usage(payload: Any) -> Usage:
    payload = payload or {}
    return Usage(input_tokens=payload.get("prompt_tokens") or 0,
                 output_tokens=payload.get("completion_tokens") or 0)


class UpstreamError(RuntimeError):
    """Groq answers HTTP 200 and puts the failure in the body — an unroutable tool call,
    a token budget over the model's limit. Swallowing that produces an empty answer that
    looks like the model had nothing to say, so it is raised instead."""

    def __init__(self, message: str, status: int | None = None):
        super().__init__(message)
        self.status = status


def raise_for_status(response: httpx.Response, body: str) -> None:
    """`response.raise_for_status()` reports only the status, and the reason a request was
    rejected is entirely in the body — without it a 400 says nothing about which message
    or tool call the provider objected to."""
    if response.is_success:
        return
    detail = body.strip()[:500]
    try:
        error = json.loads(body).get("error")
        detail = (error.get("message") if isinstance(error, dict) else str(error)) or detail
    except (ValueError, AttributeError):
        pass
    raise UpstreamError(f"{response.status_code} from {response.request.url}: {detail}",
                        response.status_code)


def raise_for_error(payload: dict[str, Any]) -> None:
    error = payload.get("error")
    if error:
        detail = error.get("message") if isinstance(error, dict) else str(error)
        raise UpstreamError(str(detail)[:300])


def to_message(payload: dict[str, Any]) -> Message:
    raise_for_error(payload)
    choices = payload.get("choices") or [{}]
    choice = choices[0]
    body = choice.get("message") or {}
    return Message(content=_blocks(body.get("content"), body.get("tool_calls")),
                   stop_reason=FINISH_REASONS.get(choice.get("finish_reason") or "stop", "end_turn"),
                   usage=_usage(payload.get("usage")))


# --------------------------------------------------------------------------- client

class GroqClient:
    """Mimics `anthropic.AsyncAnthropic` over Groq's OpenAI-compatible endpoint.

    Only `messages.create` and `messages.stream` exist, because those are the only two
    calls generation.py makes.
    """

    def __init__(self, api_key: str | None = None, model: str | None = None,
                 base_url: str | None = None, timeout: float | None = None,
                 max_tokens: int | None = None,
                 transport: httpx.AsyncBaseTransport | None = None):
        settings = get_settings()
        raw_key = api_key if api_key is not None else settings.groq_api_key
        # Comma-separated: the free tier limits tokens per minute per key, and a second
        # key doubles the budget without any coordination.
        self.api_keys = [key.strip() for key in raw_key.split(",") if key.strip()] or [raw_key]
        self.retry_pause = settings.groq_retry_pause_seconds
        self.retry_passes = max(1, settings.groq_retry_passes)
        self.model = model or settings.groq_model
        self.base_url = (base_url or settings.groq_base_url).rstrip("/")
        self.timeout = settings.groq_timeout_seconds if timeout is None else timeout
        # Anthropic's budget covers thinking plus answer and is sized in the tens of
        # thousands; Groq rejects anything over the model's own completion limit, so the
        # incoming value is a ceiling to clamp rather than a number to forward.
        self.max_tokens = settings.groq_max_tokens if max_tokens is None else max_tokens
        self.transport = transport
        self.messages = _Messages(self)

    @property
    def api_key(self) -> str:
        return self.api_keys[0]

    def headers(self, key: str | None = None) -> dict[str, str]:
        return {"Authorization": f"Bearer {key or self.api_key}", "Content-Type": "application/json"}

    def attempts(self) -> list[tuple[str, bool, bool]]:
        """(key, pause_before, is_last) — every key once, then the whole set again, each
        later pass preceded by one pause. The first pass costs nothing when a spare key
        is under its limit; the pauses only happen when they were all over it."""
        rotation = self.api_keys * self.retry_passes
        return [(key, index % len(self.api_keys) == 0 and index > 0, index == len(rotation) - 1)
                for index, key in enumerate(rotation)]

    async def pause(self, response: httpx.Response | None = None) -> None:
        after = response.headers.get("retry-after") if response is not None else None
        try:
            seconds = min(float(after), self.retry_pause) if after else self.retry_pause
        except ValueError:
            seconds = self.retry_pause
        await anyio.sleep(seconds)

    def payload(self, request: dict[str, Any], *, stream: bool) -> dict[str, Any]:
        body: dict[str, Any] = {
            "model": self.model,
            "max_tokens": min(int(request.get("max_tokens") or self.max_tokens), self.max_tokens),
            "messages": [{"role": "system", "content": system_text(request.get("system"))},
                         *convert_messages(request.get("messages") or [])],
            "stream": stream,
        }
        if request.get("tools"):
            body["tools"] = convert_tools(request["tools"])
        if stream:
            # Without this the usage totals never arrive and every streamed turn reports
            # zero tokens.
            body["stream_options"] = {"include_usage": True}
        return body

    def http(self) -> httpx.AsyncClient:
        return httpx.AsyncClient(timeout=self.timeout, transport=self.transport)

    @property
    def url(self) -> str:
        return f"{self.base_url}/chat/completions"


class _Messages:
    def __init__(self, client: GroqClient):
        self._client = client

    async def create(self, **request: Any) -> Message:
        client = self._client
        body = client.payload(request, stream=False)
        async with client.http() as http:
            refused: httpx.Response | None = None
            for key, pause_before, is_last in client.attempts():
                if pause_before:
                    await client.pause(refused)
                try:
                    response = await http.post(client.url, headers=client.headers(key), json=body)
                except httpx.TransportError as exc:
                    # A dropped connection is not an answer. Retried like a 5xx, and only
                    # reported once every attempt has been spent.
                    if is_last:
                        raise UpstreamError(f"could not reach {client.url}: {exc}") from None
                    refused = None
                    continue
                if not response.is_success and not is_last \
                        and is_retryable(response.status_code, response.text):
                    refused = response
                    continue
                raise_for_status(response, response.text)
                return to_message(response.json())
        raise UpstreamError("no attempt was made")  # pragma: no cover - attempts() is never empty

    def stream(self, **request: Any) -> "_StreamContext":
        return _StreamContext(self._client, request)


class _StreamContext:
    """`async with client.messages.stream(...) as stream:` — same shape as the SDK's."""

    def __init__(self, client: GroqClient, request: dict[str, Any]):
        self._client = client
        self._request = request
        self._http: httpx.AsyncClient | None = None
        self._entered: Any = None
        self._response: httpx.Response | None = None
        self._final: Message | None = None

    async def __aenter__(self) -> "_StreamContext":
        client = self._client
        body = client.payload(self._request, stream=True)
        self._http = client.http()
        try:
            refused: httpx.Response | None = None
            for key, pause_before, is_last in client.attempts():
                if pause_before:
                    await client.pause(refused)
                entered = self._http.stream("POST", client.url, headers=client.headers(key),
                                            json=body)
                try:
                    response = await entered.__aenter__()
                except httpx.TransportError as exc:
                    # Nothing has been yielded, so the attempt is thrown away whole.
                    if is_last:
                        raise UpstreamError(f"could not reach {client.url}: {exc}") from None
                    refused = None
                    continue
                if not response.is_success:
                    # The body is the only place the rejection is explained, and on a
                    # streamed response it has not been read yet.
                    detail = (await response.aread()).decode(errors="replace")
                    if not is_last and is_retryable(response.status_code, detail):
                        # Nothing has been yielded, so the whole attempt is thrown away.
                        await entered.__aexit__(None, None, None)
                        refused = response
                        continue
                    self._entered, self._response = entered, response
                    raise_for_status(response, detail)
                self._entered, self._response = entered, response
                return self
        except BaseException:
            if self._entered is not None:
                await self._entered.__aexit__(None, None, None)
            await self._http.aclose()
            raise
        raise UpstreamError("no attempt was made")  # pragma: no cover - attempts() is never empty

    async def __aexit__(self, *exc: Any) -> bool:
        # Closes the socket even when the consumer walked away mid-stream, which is the
        # whole point of the context manager here.
        try:
            if self._entered is not None:
                await self._entered.__aexit__(*exc)
        finally:
            if self._http is not None:
                await self._http.aclose()
        return False

    @property
    def text_stream(self) -> Any:
        return self._iter_text()

    async def _iter_text(self) -> Any:
        parts: list[str] = []
        calls: dict[int, dict[str, str]] = {}
        finish, usage = "stop", {}
        frames, other = 0, []
        assert self._response is not None
        async for line in self._response.aiter_lines():
            if not line.startswith("data:"):
                # A 200 whose body is a plain JSON error rather than an event stream.
                # Collected, not ignored: ignoring it ends the turn with an empty answer.
                if line.strip():
                    other.append(line)
                continue
            data = line[5:].strip()
            if data == "[DONE]":
                break
            try:
                chunk = json.loads(data)
            except ValueError:  # a keep-alive or a truncated frame is not fatal
                continue
            frames += 1
            raise_for_error(chunk)
            if chunk.get("usage"):
                usage = chunk["usage"]
            for choice in chunk.get("choices") or []:
                if choice.get("finish_reason"):
                    finish = choice["finish_reason"]
                delta = choice.get("delta") or {}
                piece = delta.get("content")
                if piece:
                    parts.append(piece)
                    yield piece
                for call in delta.get("tool_calls") or []:
                    # Arguments arrive split across frames and are keyed by index, not id.
                    slot = calls.setdefault(call.get("index", 0), {"id": "", "name": "", "arguments": ""})
                    if call.get("id"):
                        slot["id"] = call["id"]
                    function = call.get("function") or {}
                    if function.get("name"):
                        slot["name"] = function["name"]
                    if function.get("arguments"):
                        slot["arguments"] += function["arguments"]
        if not frames:
            body = "\n".join(other)[:300]
            raise UpstreamError(body or "the upstream returned an empty response stream")
        self._final = Message(
            content=_blocks("".join(parts),
                            [{"id": c["id"], "function": {"name": c["name"], "arguments": c["arguments"]}}
                             for _, c in sorted(calls.items())]),
            stop_reason=FINISH_REASONS.get(finish, "end_turn"),
            usage=_usage(usage))

    async def get_final_message(self) -> Message:
        # None when the consumer abandoned the iterator; an empty message keeps the caller
        # on its normal path instead of raising into a half-finished turn.
        return self._final if self._final is not None else Message()


# --------------------------------------------------------------------------- selection

def missing_key_message() -> str:
    return ("No LLM API key is set. Copy .env.example to .env and fill in ANTHROPIC_API_KEY, "
            "or set GROQ_API_KEY to use Groq instead; the service cannot generate answers "
            "without one of them.")


def build_client() -> Any:
    """Anthropic when its key is set, Groq when only that one is."""
    settings = get_settings()
    if settings.anthropic_api_key:
        import anthropic
        return anthropic.AsyncAnthropic(api_key=settings.anthropic_api_key)
    if settings.groq_api_key:
        return GroqClient()
    raise RuntimeError(missing_key_message())
