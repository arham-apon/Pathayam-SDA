"""Unit tests for the Groq adapter in app/llm.py.

The adapter is the only place where an Anthropic-shaped request becomes an OpenAI-shaped
one and back, so every translation is pinned here. No test reaches the network: the HTTP
layer is an `httpx.MockTransport`, and the provider selection is driven through Settings.
"""
import json
from types import SimpleNamespace

import httpx
import pytest

from app import llm
from app.config import get_settings
from app.generation import MODEL, SYSTEM_PROMPT, build_request
from app.llm import (FINISH_REASONS, GroqClient, Message, TextBlock, ToolUseBlock, UpstreamError,
                     Usage, build_client, convert_messages, convert_tools, missing_key_message,
                     system_text, to_message)
from app.tools import TOOLS

CHUNKS = "data: {chunk}\n\n"


def sse(*chunks: dict, done: bool = True) -> bytes:
    body = "".join(f"data: {json.dumps(chunk)}\n\n" for chunk in chunks)
    return (body + "data: [DONE]\n\n").encode() if done else body.encode()


def delta(content: str | None = None, tool_calls=None, finish=None, usage=None) -> dict:
    choice: dict = {"index": 0, "delta": {}, "finish_reason": finish}
    if content is not None:
        choice["delta"]["content"] = content
    if tool_calls is not None:
        choice["delta"]["tool_calls"] = tool_calls
    chunk: dict = {"choices": [choice]}
    if usage is not None:
        chunk["usage"] = usage
    return chunk


def completion(content=None, tool_calls=None, finish="stop", usage=None) -> dict:
    message: dict = {"role": "assistant"}
    if content is not None:
        message["content"] = content
    if tool_calls is not None:
        message["tool_calls"] = tool_calls
    return {"choices": [{"index": 0, "message": message, "finish_reason": finish}],
            "usage": usage if usage is not None else {"prompt_tokens": 11, "completion_tokens": 3}}


def call(name="lookup_my_trips", arguments='{"limit": 2}', call_id="call_1") -> dict:
    return {"id": call_id, "type": "function", "function": {"name": name, "arguments": arguments}}


def client_with(handler, **kwargs) -> GroqClient:
    client = GroqClient(api_key="test-key", model="test-model",
                        base_url="https://groq.test/openai/v1",
                        transport=httpx.MockTransport(handler), **kwargs)
    client.retry_pause = 0.0  # no test waits on a real backoff
    return client


def _as_response(payload: dict | bytes, status: int) -> httpx.Response:
    if isinstance(payload, bytes):
        return httpx.Response(status, content=payload, headers={"content-type": "text/event-stream"})
    return httpx.Response(status, json=payload)


def responding(payload: dict | bytes, status: int = 200):
    """A transport that answers every request identically and records what it saw."""
    seen: list[dict] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(json.loads(request.content))
        return _as_response(payload, status)

    return handler, seen


def responding_in_turn(*replies: tuple[int, dict | bytes]):
    """Answers each request with the next reply, then repeats the last one. Records the
    bearer token of every request so key rotation is observable."""
    keys: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        keys.append(request.headers["Authorization"].removeprefix("Bearer "))
        status, payload = replies[min(len(keys) - 1, len(replies) - 1)]
        return _as_response(payload, status)

    return handler, keys


# --------------------------------------------------------------------------- system prompt

def test_a_plain_string_system_prompt_passes_through():
    assert system_text("be terse") == "be terse"


def test_system_blocks_are_joined_and_the_cache_breakpoint_is_dropped():
    blocks = [{"type": "text", "text": "one", "cache_control": {"type": "ephemeral"}},
              {"type": "text", "text": "two"}]
    assert system_text(blocks) == "one\n\ntwo"


@pytest.mark.parametrize("value", [None, [], [{"type": "image"}]])
def test_a_missing_or_non_text_system_prompt_is_empty_not_an_error(value):
    assert system_text(value) == ""


# --------------------------------------------------------------------------- tools

def test_the_input_schema_becomes_the_function_parameters():
    converted = convert_tools(TOOLS)
    assert [t["function"]["name"] for t in converted] == [t["name"] for t in TOOLS]
    assert converted[0]["type"] == "function"
    assert converted[0]["function"]["parameters"] == TOOLS[0]["input_schema"]


@pytest.mark.parametrize("value", [None, []])
def test_no_tools_converts_to_an_empty_list(value):
    assert convert_tools(value) == []


def test_a_tool_without_a_description_still_converts():
    assert convert_tools([{"name": "t", "input_schema": {"type": "object"}}])[0]["function"]["description"] == ""


# --------------------------------------------------------------------------- messages

def test_a_plain_text_turn_is_copied_verbatim():
    assert convert_messages([{"role": "user", "content": "hi"}]) == [{"role": "user", "content": "hi"}]


def test_an_assistant_tool_use_turn_becomes_openai_tool_calls():
    blocks = [TextBlock(text="checking"), ToolUseBlock(id="t1", name="lookup_my_trips", input={"limit": 2})]
    converted = convert_messages([{"role": "assistant", "content": blocks}])
    assert converted == [{"role": "assistant", "content": "checking",
                          "tool_calls": [{"id": "t1", "type": "function",
                                          "function": {"name": "lookup_my_trips",
                                                       "arguments": '{"limit": 2}'}}]}]


def test_an_assistant_turn_with_no_text_keeps_an_empty_content_field():
    """OpenAI requires the key to be present even when the turn is only tool calls."""
    converted = convert_messages([{"role": "assistant",
                                   "content": [ToolUseBlock(id="t1", name="x", input={})]}])
    assert converted[0]["content"] == ""
    assert converted[0]["tool_calls"][0]["function"]["arguments"] == "{}"


def test_a_tool_use_block_with_no_input_serialises_to_an_empty_object():
    converted = convert_messages([{"role": "assistant",
                                   "content": [ToolUseBlock(id="t1", name="x", input=None)]}])
    assert converted[0]["tool_calls"][0]["function"]["arguments"] == "{}"


def test_each_tool_result_becomes_its_own_tool_message():
    """Anthropic packs every result into one user message; OpenAI wants one each."""
    results = [{"type": "tool_result", "tool_use_id": "t1", "content": '{"trips": []}'},
               {"type": "tool_result", "tool_use_id": "t2", "content": '{"error": "not_found"}'}]
    assert convert_messages([{"role": "user", "content": results}]) == [
        {"role": "tool", "tool_call_id": "t1", "content": '{"trips": []}'},
        {"role": "tool", "tool_call_id": "t2", "content": '{"error": "not_found"}'}]


def test_a_non_string_tool_result_is_serialised():
    results = [{"type": "tool_result", "tool_use_id": "t1", "content": {"ok": True}}]
    assert convert_messages([{"role": "user", "content": results}])[0]["content"] == '{"ok": true}'


def test_a_whole_tool_round_trip_converts_in_order():
    messages = [{"role": "user", "content": "what did my last trip cost?"},
                {"role": "assistant", "content": [ToolUseBlock(id="t1", name="lookup_my_trips", input={})]},
                {"role": "user", "content": [{"type": "tool_result", "tool_use_id": "t1",
                                              "content": '{"trips": []}'}]}]
    assert [m["role"] for m in convert_messages(messages)] == ["user", "assistant", "tool"]


def test_an_empty_message_list_converts_to_nothing():
    assert convert_messages([]) == []


# --------------------------------------------------------------------------- responses

def test_a_text_completion_becomes_one_text_block():
    message = to_message(completion(content="BDT 30.00 [1]."))
    assert message.content == [TextBlock(text="BDT 30.00 [1].")]
    assert message.stop_reason == "end_turn"
    assert (message.usage.input_tokens, message.usage.output_tokens) == (11, 3)


def test_tool_calls_become_tool_use_blocks_with_parsed_input():
    message = to_message(completion(tool_calls=[call()], finish="tool_calls"))
    assert message.stop_reason == "tool_use"
    assert message.content == [ToolUseBlock(id="call_1", name="lookup_my_trips", input={"limit": 2})]


def test_text_and_tool_calls_in_one_turn_keep_both_blocks():
    message = to_message(completion(content="one moment", tool_calls=[call()], finish="tool_calls"))
    assert [block.type for block in message.content] == ["text", "tool_use"]


@pytest.mark.parametrize("finish,expected", sorted(FINISH_REASONS.items()))
def test_every_finish_reason_maps_to_an_anthropic_stop_reason(finish, expected):
    assert to_message(completion(content="x", finish=finish)).stop_reason == expected


def test_an_unknown_finish_reason_falls_back_to_end_turn():
    assert to_message(completion(content="x", finish="something_new")).stop_reason == "end_turn"


def test_a_null_finish_reason_falls_back_to_end_turn():
    assert to_message(completion(content="x", finish=None)).stop_reason == "end_turn"


@pytest.mark.parametrize("arguments", ["not json", "", None, "[1, 2]", "null"])
def test_unparseable_tool_arguments_become_an_empty_input_not_a_crash(arguments):
    """The tool handler turns an empty input into a bad_request result the model can
    react to. Raising here would take the whole chat turn down instead."""
    message = to_message(completion(tool_calls=[call(arguments=arguments)], finish="tool_calls"))
    assert message.content[0].input == {}


def test_tool_arguments_that_arrive_already_parsed_are_kept():
    message = to_message(completion(tool_calls=[call(arguments={"limit": 3})], finish="tool_calls"))
    assert message.content[0].input == {"limit": 3}


def test_an_empty_content_string_produces_no_text_block():
    assert to_message(completion(content="")).content == []


def test_a_response_with_no_choices_is_an_empty_message():
    message = to_message({"choices": [], "usage": {"prompt_tokens": 5}})
    assert message.content == [] and message.usage.input_tokens == 5


def test_missing_usage_counts_as_zero():
    usage = to_message({"choices": [{"message": {"content": "x"}, "finish_reason": "stop"}]}).usage
    assert usage == Usage(0, 0, 0)


def test_an_error_body_raises_rather_than_returning_an_empty_answer():
    """A 200 with an error inside is Groq's way of reporting a failed tool call. Treating
    it as an empty completion would surface as the assistant having nothing to say."""
    with pytest.raises(UpstreamError, match="over the limit"):
        to_message({"error": {"message": "requested tokens are over the limit"}})


def test_a_non_dict_error_body_still_raises():
    with pytest.raises(UpstreamError, match="boom"):
        to_message({"error": "boom"})


# --------------------------------------------------------------------------- request payload

def test_the_anthropic_model_id_is_replaced_with_the_groq_one():
    body = client_with(lambda r: httpx.Response(200)).payload(build_request([], max_tokens=100),
                                                              stream=False)
    assert body["model"] == "test-model" != MODEL


def test_the_system_prompt_leads_the_message_list():
    body = client_with(lambda r: httpx.Response(200)).payload(
        build_request([{"role": "user", "content": "hi"}], max_tokens=100), stream=False)
    assert body["messages"][0] == {"role": "system", "content": SYSTEM_PROMPT}
    assert body["messages"][1] == {"role": "user", "content": "hi"}


def test_max_tokens_is_clamped_to_the_groq_ceiling():
    """build_request asks for 64000 on the streaming path — Anthropic's budget covers
    thinking too. Groq rejects anything past the model's own completion limit."""
    client = client_with(lambda r: httpx.Response(200), max_tokens=4096)
    assert client.payload(build_request([], max_tokens=64000), stream=False)["max_tokens"] == 4096
    assert client.payload(build_request([], max_tokens=100), stream=False)["max_tokens"] == 100


def test_the_anthropic_only_keys_are_dropped():
    body = client_with(lambda r: httpx.Response(200)).payload(build_request([], max_tokens=100),
                                                              stream=False)
    for key in ("thinking", "output_config", "system"):
        assert key not in body


def test_streaming_asks_for_usage_and_non_streaming_does_not():
    client = client_with(lambda r: httpx.Response(200))
    request = build_request([], max_tokens=100)
    assert client.payload(request, stream=True)["stream_options"] == {"include_usage": True}
    assert "stream_options" not in client.payload(request, stream=False)


def test_a_request_without_tools_omits_the_key():
    client = client_with(lambda r: httpx.Response(200))
    assert "tools" not in client.payload({"max_tokens": 10, "messages": []}, stream=False)


def test_the_base_url_keeps_no_trailing_slash():
    assert GroqClient(api_key="k", base_url="https://groq.test/v1/").url == "https://groq.test/v1/chat/completions"


def test_the_api_key_travels_as_a_bearer_token():
    assert GroqClient(api_key="k").headers()["Authorization"] == "Bearer k"


# --------------------------------------------------------------------------- create

async def test_create_posts_the_translated_body_and_returns_a_message():
    handler, seen = responding(completion(content="hello"))
    message = await client_with(handler).messages.create(**build_request(
        [{"role": "user", "content": "hi"}], max_tokens=100))
    assert message.content == [TextBlock(text="hello")]
    assert seen[0]["stream"] is False
    assert [t["function"]["name"] for t in seen[0]["tools"]] == [t["name"] for t in TOOLS]


async def test_create_raises_with_the_body_on_an_http_error_status():
    """The status alone does not say which message the provider objected to."""
    handler, _ = responding({"error": {"message": "invalid api key"}}, status=401)
    with pytest.raises(UpstreamError, match="invalid api key") as caught:
        await client_with(handler).messages.create(**build_request([], max_tokens=100))
    assert caught.value.status == 401


async def test_a_non_json_error_body_is_still_reported():
    handler, _ = responding(b"<html>502 Bad Gateway</html>", status=400)
    with pytest.raises(UpstreamError, match="Bad Gateway"):
        await client_with(handler).messages.create(**build_request([], max_tokens=100))


async def test_a_rejected_key_is_not_retried():
    """401 is a fact about the key, not a transient condition. Retrying it just multiplies
    the latency in front of the same failure."""
    handler, keys = responding_in_turn((401, {"error": {"message": "invalid api key"}}))
    with pytest.raises(UpstreamError):
        await client_with(handler).messages.create(**build_request([], max_tokens=100))
    assert len(keys) == 1


async def test_create_raises_on_a_200_that_carries_an_error():
    handler, _ = responding({"error": {"message": "rate limited"}})
    with pytest.raises(UpstreamError, match="rate limited"):
        await client_with(handler).messages.create(**build_request([], max_tokens=100))


# --------------------------------------------------------------------------- stream

async def collect(client: GroqClient, **request):
    request = request or build_request([{"role": "user", "content": "hi"}], max_tokens=100)
    async with client.messages.stream(**request) as stream:
        chunks = [text async for text in stream.text_stream]
        return chunks, await stream.get_final_message()


async def test_text_deltas_are_yielded_in_order_and_accumulated():
    body = sse(delta(content="The fee "), delta(content="is BDT 30."),
               delta(finish="stop"), {"choices": [], "usage": {"prompt_tokens": 9, "completion_tokens": 4}})
    handler, seen = responding(body)
    chunks, final = await collect(client_with(handler))
    assert chunks == ["The fee ", "is BDT 30."]
    assert final.content == [TextBlock(text="The fee is BDT 30.")]
    assert final.stop_reason == "end_turn"
    assert (final.usage.input_tokens, final.usage.output_tokens) == (9, 4)
    assert seen[0]["stream"] is True


async def test_tool_call_arguments_split_across_frames_are_reassembled():
    body = sse(
        delta(tool_calls=[{"index": 0, "id": "t1", "type": "function",
                           "function": {"name": "lookup_my_trips", "arguments": '{"li'}}]),
        delta(tool_calls=[{"index": 0, "function": {"arguments": 'mit": 3}'}}]),
        delta(finish="tool_calls"))
    handler, _ = responding(body)
    chunks, final = await collect(client_with(handler))
    assert chunks == []
    assert final.stop_reason == "tool_use"
    assert final.content == [ToolUseBlock(id="t1", name="lookup_my_trips", input={"limit": 3})]


async def test_parallel_tool_calls_are_kept_apart_by_index_and_ordered():
    body = sse(
        delta(tool_calls=[{"index": 1, "id": "b", "function": {"name": "estimate_fare", "arguments": "{}"}},
                          {"index": 0, "id": "a", "function": {"name": "lookup_my_trips", "arguments": "{}"}}]),
        delta(finish="tool_calls"))
    handler, _ = responding(body)
    _, final = await collect(client_with(handler))
    assert [block.id for block in final.content] == ["a", "b"]


async def test_text_before_a_tool_call_is_kept_alongside_it():
    body = sse(delta(content="checking"),
               delta(tool_calls=[{"index": 0, "id": "t1",
                                  "function": {"name": "lookup_my_trips", "arguments": "{}"}}]),
               delta(finish="tool_calls"))
    handler, _ = responding(body)
    chunks, final = await collect(client_with(handler))
    assert chunks == ["checking"]
    assert [block.type for block in final.content] == ["text", "tool_use"]


async def test_an_error_frame_mid_stream_raises():
    handler, _ = responding(sse(delta(content="partial"), {"error": {"message": "tool_use_failed"}}))
    with pytest.raises(UpstreamError, match="tool_use_failed"):
        await collect(client_with(handler))


async def test_a_200_whose_body_is_not_an_event_stream_raises_with_the_body():
    """Silently ignoring it ends the turn with an empty answer that reads like the model
    had nothing to say."""
    handler, _ = responding(b'{"error": {"message": "model decommissioned"}}')
    with pytest.raises(UpstreamError, match="model decommissioned"):
        await collect(client_with(handler))


async def test_an_empty_stream_raises_rather_than_answering_with_nothing():
    handler, _ = responding(b"data: [DONE]\n\n")
    with pytest.raises(UpstreamError, match="empty response stream"):
        await collect(client_with(handler))


async def test_keep_alive_and_unparseable_frames_are_skipped():
    body = (b": ping\n\n" + b"data: not-json\n\n"
            + sse(delta(content="ok"), delta(finish="stop")))
    handler, _ = responding(body)
    chunks, final = await collect(client_with(handler))
    assert chunks == ["ok"] and final.stop_reason == "end_turn"


async def test_abandoning_the_stream_still_yields_a_usable_final_message():
    """The client disconnecting mid-answer must not raise out of the generator."""
    handler, _ = responding(sse(delta(content="a"), delta(content="b"), delta(finish="stop")))
    async with client_with(handler).messages.stream(
            **build_request([{"role": "user", "content": "hi"}], max_tokens=100)) as stream:
        async for _ in stream.text_stream:
            break
        final = await stream.get_final_message()
    assert final == Message()


async def test_stream_raises_with_the_body_on_an_http_error_status():
    handler, _ = responding({"error": {"message": "tool call did not validate"}}, status=400)
    with pytest.raises(UpstreamError, match="tool call did not validate"):
        await collect(client_with(handler))


# --------------------------------------------------------------------------- rate limits

RATE_LIMITED = (429, {"error": {"message": "rate limit reached for tokens per minute"}})


def two_key_client(handler) -> GroqClient:
    client = GroqClient(api_key="key-a, key-b", model="m", base_url="https://groq.test/v1",
                        transport=httpx.MockTransport(handler))
    client.retry_pause = 0.0
    return client


def test_a_comma_separated_key_list_is_split():
    assert GroqClient(api_key="key-a, key-b").api_keys == ["key-a", "key-b"]
    assert GroqClient(api_key="key-a").api_keys == ["key-a"]


def test_the_first_key_is_the_one_reported_as_the_api_key():
    assert GroqClient(api_key="key-a,key-b").api_key == "key-a"


def test_the_attempt_order_is_every_key_then_every_key_again_after_a_pause():
    client = GroqClient(api_key="a,b")
    client.retry_passes = 3
    attempts = client.attempts()
    assert [key for key, _, _ in attempts] == ["a", "b", "a", "b", "a", "b"]
    assert [pause for _, pause, _ in attempts] == [False, False, True, False, True, False]
    assert [last for _, _, last in attempts] == [False] * 5 + [True]


def test_a_single_key_still_gets_one_attempt_per_pass():
    client = GroqClient(api_key="only")
    client.retry_passes = 2
    assert client.attempts() == [("only", False, False), ("only", True, True)]


async def test_a_rate_limited_key_falls_through_to_the_next_one():
    """The free tier limits tokens per minute per key, so the spare key is the fast path
    out of a 429 — no wait at all."""
    handler, keys = responding_in_turn(RATE_LIMITED, (200, completion(content="ok")))
    message = await two_key_client(handler).messages.create(**build_request([], max_tokens=100))
    assert keys == ["key-a", "key-b"]
    assert message.content == [TextBlock(text="ok")]


async def test_every_key_rate_limited_retries_the_whole_set_once_more():
    handler, keys = responding_in_turn(RATE_LIMITED, RATE_LIMITED, (200, completion(content="ok")))
    await two_key_client(handler).messages.create(**build_request([], max_tokens=100))
    assert keys == ["key-a", "key-b", "key-a"]


async def test_a_persistent_rate_limit_surfaces_after_the_last_attempt():
    handler, keys = responding_in_turn(RATE_LIMITED)
    client = two_key_client(handler)
    with pytest.raises(UpstreamError, match="rate limit"):
        await client.messages.create(**build_request([], max_tokens=100))
    assert len(keys) == len(client.api_keys) * client.retry_passes


# --------------------------------------------------------------------------- tool failures

TOOL_FAILED = (400, {"error": {"message": "Failed to call a function. Please adjust your prompt.",
                               "type": "invalid_request_error", "code": "tool_use_failed"}})


async def test_a_failed_tool_call_is_retried_because_sampling_produced_it():
    """Groq answers 400 when the model emits a tool call it cannot parse. The same
    request usually succeeds on the next attempt, so failing the turn is premature."""
    handler, keys = responding_in_turn(TOOL_FAILED, (200, completion(content="ok")))
    message = await two_key_client(handler).messages.create(**build_request([], max_tokens=100))
    assert len(keys) == 2
    assert message.content == [TextBlock(text="ok")]


async def test_streaming_retries_a_failed_tool_call_too():
    handler, keys = responding_in_turn(TOOL_FAILED, (200, sse(delta(content="ok"), delta(finish="stop"))))
    chunks, _ = await collect(two_key_client(handler))
    assert len(keys) == 2 and chunks == ["ok"]


async def test_a_persistent_tool_failure_surfaces_with_the_provider_message():
    handler, _ = responding_in_turn(TOOL_FAILED)
    with pytest.raises(UpstreamError, match="Failed to call a function"):
        await two_key_client(handler).messages.create(**build_request([], max_tokens=100))


async def test_an_ordinary_400_is_not_retried():
    """A malformed request is a fact about the request. Retrying it just multiplies the
    latency in front of the same failure."""
    handler, keys = responding_in_turn((400, {"error": {"message": "model does not exist"}}))
    with pytest.raises(UpstreamError, match="model does not exist"):
        await two_key_client(handler).messages.create(**build_request([], max_tokens=100))
    assert len(keys) == 1


async def test_streaming_rotates_keys_on_a_rate_limit_too():
    body = sse(delta(content="ok"), delta(finish="stop"))
    handler, keys = responding_in_turn(RATE_LIMITED, (200, body))
    chunks, final = await collect(two_key_client(handler))
    assert keys == ["key-a", "key-b"]
    assert chunks == ["ok"] and final.stop_reason == "end_turn"


async def test_a_retry_after_header_shorter_than_the_ceiling_is_honoured(monkeypatch):
    slept: list[float] = []

    async def record(seconds):
        slept.append(seconds)

    monkeypatch.setattr(llm.anyio, "sleep", record)
    handler, _ = responding_in_turn(
        (429, {"error": {"message": "slow down"}}), (200, completion(content="ok")))
    client = GroqClient(api_key="only-key", model="m", base_url="https://groq.test/v1",
                        transport=httpx.MockTransport(handler))
    client.retry_pause = 30.0
    await client.messages.create(**build_request([], max_tokens=100))
    assert slept == [30.0]  # no retry-after header, so the ceiling is the wait


@pytest.mark.parametrize("header,expected", [("1.5", 1.5), ("600", 4.0), ("soon", 4.0), (None, 4.0)])
async def test_the_wait_is_the_retry_after_capped_at_the_ceiling(header, expected):
    headers = {"retry-after": header} if header is not None else {}
    client = GroqClient(api_key="k")
    client.retry_pause = 4.0
    slept: list[float] = []

    async def record(seconds):
        slept.append(seconds)

    original, llm.anyio.sleep = llm.anyio.sleep, record
    try:
        await client.pause(httpx.Response(429, headers=headers))
    finally:
        llm.anyio.sleep = original
    assert slept == [expected]


# --------------------------------------------------------------------------- provider choice

@pytest.fixture
def settings(monkeypatch):
    def apply(**values):
        for key in ("ANTHROPIC_API_KEY", "GROQ_API_KEY"):
            monkeypatch.setenv(key, values.get(key.lower(), ""))
        get_settings.cache_clear()
    yield apply
    get_settings.cache_clear()


def test_anthropic_wins_when_both_keys_are_set(settings):
    settings(anthropic_api_key="sk-ant-test", groq_api_key="gsk-test")
    assert type(build_client()).__name__ == "AsyncAnthropic"


def test_groq_is_used_when_only_its_key_is_set(settings):
    settings(groq_api_key="gsk-test")
    client = build_client()
    assert isinstance(client, GroqClient) and client.api_key == "gsk-test"


def test_no_key_at_all_names_both_variables(settings):
    settings()
    with pytest.raises(RuntimeError) as caught:
        build_client()
    assert "ANTHROPIC_API_KEY" in str(caught.value) and "GROQ_API_KEY" in str(caught.value)
    assert missing_key_message() == str(caught.value)


@pytest.mark.parametrize("message", [
    "Failed to call a function. Please adjust your prompt.",
    "tool call validation failed: attempted to call tool 'x' which was not in request.tools",
    "tool_use_failed",
])
async def test_every_wording_of_a_failed_tool_call_is_retried(message):
    """Groq words this three different ways depending on how the call failed. Missing one
    of them turns a retryable blip into a dead chat turn."""
    handler, keys = responding_in_turn((400, {"error": {"message": message}}),
                                       (200, completion(content="ok")))
    await two_key_client(handler).messages.create(**build_request([], max_tokens=100))
    assert len(keys) == 2


# --------------------------------------------------------------------------- transport

def dropping(*, then: tuple[int, dict | bytes] | None = None):
    """Drops the connection on the first attempt, then answers (or keeps dropping)."""
    attempts: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        attempts.append(request.headers["Authorization"])
        if then is None or len(attempts) == 1:
            raise httpx.RemoteProtocolError("Server disconnected without sending a response.",
                                            request=request)
        return _as_response(then[1], then[0])

    return handler, attempts


async def test_a_dropped_connection_is_retried_not_reported():
    """`Server disconnected without sending a response` is not an answer, and it is not
    a status either — without this the whole chat turn fails on a transport blip."""
    handler, attempts = dropping(then=(200, completion(content="ok")))
    message = await two_key_client(handler).messages.create(**build_request([], max_tokens=100))
    assert len(attempts) == 2
    assert message.content == [TextBlock(text="ok")]


async def test_a_persistent_transport_failure_surfaces_after_every_attempt():
    handler, attempts = dropping()
    client = two_key_client(handler)
    with pytest.raises(UpstreamError, match="could not reach"):
        await client.messages.create(**build_request([], max_tokens=100))
    assert len(attempts) == len(client.api_keys) * client.retry_passes


async def test_streaming_retries_a_dropped_connection_too():
    handler, attempts = dropping(then=(200, sse(delta(content="ok"), delta(finish="stop"))))
    chunks, _ = await collect(two_key_client(handler))
    assert len(attempts) == 2 and chunks == ["ok"]


async def test_a_persistent_transport_failure_on_the_stream_surfaces():
    handler, _ = dropping()
    with pytest.raises(UpstreamError, match="could not reach"):
        await collect(two_key_client(handler))


async def test_a_timeout_is_retried_like_any_other_transport_failure():
    attempts: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        attempts.append("x")
        if len(attempts) == 1:
            raise httpx.ReadTimeout("timed out", request=request)
        return _as_response(completion(content="ok"), 200)

    await two_key_client(handler).messages.create(**build_request([], max_tokens=100))
    assert len(attempts) == 2
