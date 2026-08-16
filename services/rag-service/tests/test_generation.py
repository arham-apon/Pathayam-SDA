"""Claude contract tests — D14, D15, D16, D29, D34. The SDK is mocked throughout;
none of these touch the network. One opt-in live test lives at the bottom."""
import json
import os
from types import SimpleNamespace

import pytest

from app import generation
from app.auth import Principal
from app.generation import (FORBIDDEN_PARAMS, MODEL, REFUSAL_MESSAGE, SYSTEM_PROMPT, Assistant,
                            build_citations, build_messages, build_request, trim_history)
from app.retrieval import Hit
from app.tools import MAX_TOOL_ITERATIONS

RIDER = "11111111-1111-4111-8111-111111111111"
PRINCIPAL = Principal(user_id=RIDER, roles=["RIDER"], token="mock-access")


def has_live_key() -> bool:
    """Either provider is enough — the live tests assert on structure, not on wording,
    so they are meaningful against whichever one is configured."""
    from app.config import get_settings
    settings = get_settings()
    return bool(settings.anthropic_api_key or settings.groq_api_key)


def hit(chunk_id="c1", title="Cancellation Policy") -> Hit:
    return Hit(chunk_id=chunk_id, content="Cancellation Policy > Fees\nA cancellation fee of "
                                          "BDT 30.00 applies once the driver has arrived.",
               heading_path="Cancellation Policy > Fees", title=title,
               source="corpus/cancellation-policy.md", token_count=25,
               similarity=0.71, keyword_score=0.13, vector_rank=1, keyword_rank=2,
               fused_score=0.032522)


def text_block(text: str) -> SimpleNamespace:
    return SimpleNamespace(type="text", text=text)


def tool_block(name: str, tool_input: dict, block_id: str = "toolu_1") -> SimpleNamespace:
    return SimpleNamespace(type="tool_use", id=block_id, name=name, input=tool_input)


def response(content, stop_reason="end_turn", **usage) -> SimpleNamespace:
    return SimpleNamespace(content=content, stop_reason=stop_reason, stop_details=None,
                           usage=SimpleNamespace(input_tokens=usage.get("input", 100),
                                                 output_tokens=usage.get("output", 20),
                                                 cache_read_input_tokens=usage.get("cache", 80)))


class FakeMessages:
    """Records every kwargs dict the SDK was called with, and replays canned responses."""

    def __init__(self, responses):
        self.responses = list(responses)
        self.calls: list[dict] = []

    async def create(self, **kwargs):
        self.calls.append(kwargs)
        return self.responses[min(len(self.calls) - 1, len(self.responses) - 1)]

    def stream(self, **kwargs):
        self.calls.append(kwargs)
        return FakeStream(self.responses[min(len(self.calls) - 1, len(self.responses) - 1)])


class FakeStream:
    """Mimics the SDK's streaming context manager: an async `text_stream` of chunks
    plus `get_final_message()` for the accumulated message."""

    def __init__(self, final):
        self.final = final

    async def __aenter__(self):
        return self

    async def __aexit__(self, *exc):
        return False

    @property
    def text_stream(self):
        async def chunks():
            for block in self.final.content:
                if block.type == "text":
                    for word in block.text.split(" "):
                        yield word + " "
        return chunks()

    async def get_final_message(self):
        return self.final


def fake_client(*responses) -> SimpleNamespace:
    return SimpleNamespace(messages=FakeMessages(responses))


# --------------------------------------------------------------------------- request shape

def test_d34_the_request_carries_no_forbidden_sampling_parameters():
    """temperature, top_p and top_k are removed on this model and return HTTP 400."""
    kwargs = build_request([{"role": "user", "content": "hi"}], max_tokens=16000)
    for forbidden in FORBIDDEN_PARAMS:
        assert forbidden not in kwargs


def test_the_model_string_is_exact():
    assert build_request([], max_tokens=16000)["model"] == "claude-opus-5"
    assert MODEL == "claude-opus-5"


def test_thinking_is_adaptive_not_a_token_budget():
    """`{"type": "enabled", "budget_tokens": N}` is removed and returns 400."""
    thinking = build_request([], max_tokens=16000)["thinking"]
    assert thinking == {"type": "adaptive"}
    assert "budget_tokens" not in thinking


def test_effort_is_set_for_a_chat_assistant():
    assert build_request([], max_tokens=16000)["output_config"] == {"effort": "medium"}


def test_the_cache_breakpoint_is_on_the_last_system_block():
    system = build_request([], max_tokens=16000)["system"]
    assert system[-1]["cache_control"] == {"type": "ephemeral"}
    assert system[-1]["text"] == SYSTEM_PROMPT


def test_the_system_prompt_holds_nothing_volatile():
    """A timestamp or a user id in here invalidates the cache on every request."""
    import datetime
    assert str(datetime.datetime.now().year) not in SYSTEM_PROMPT
    assert RIDER not in SYSTEM_PROMPT
    assert build_request([], max_tokens=1)["system"][0]["text"] == \
        build_request([], max_tokens=1)["system"][0]["text"]


def test_retrieved_context_sits_after_the_cached_system_block():
    """Anything above the breakpoint invalidates it, and the chunks change every request."""
    messages = build_messages([], [hit()], "what is the cancellation fee")
    kwargs = build_request(messages, max_tokens=16000)
    assert "cancellation fee of BDT 30.00" not in json.dumps(kwargs["system"])
    assert "cancellation fee of BDT 30.00" in json.dumps(kwargs["messages"])


def test_max_tokens_leaves_headroom_for_thinking_plus_answer():
    assert build_request([], max_tokens=generation.MAX_TOKENS_NON_STREAMING)["max_tokens"] == 16000
    assert build_request([], max_tokens=generation.MAX_TOKENS_STREAMING)["max_tokens"] == 64000


# --------------------------------------------------------------------------- assembly

def test_d29_only_the_last_six_history_messages_are_sent():
    history = [{"role": "user" if i % 2 == 0 else "assistant", "content": f"m{i}"} for i in range(14)]
    trimmed = trim_history(history)
    assert len(trimmed) == 6
    assert [m["content"] for m in trimmed] == ["m8", "m9", "m10", "m11", "m12", "m13"]

    messages = build_messages(history, [hit()], "and now?")
    assert len(messages) == 7  # six history messages plus the new question


def test_context_blocks_are_numbered_to_match_the_citations():
    hits = [hit("a", "Fare Policy"), hit("b", "Cancellation Policy")]
    question = build_messages([], hits, "how much?")[-1]["content"]
    assert "[1] (Fare Policy" in question and "[2] (Cancellation Policy" in question
    assert [c["index"] for c in build_citations(hits)] == [1, 2]


def test_citations_carry_both_ranks_and_the_fused_score():
    citation = build_citations([hit()])[0]
    assert citation["vectorRank"] == 1 and citation["keywordRank"] == 2
    assert citation["fusedScore"] == pytest.approx(0.032522)
    assert citation["source"] == "corpus/cancellation-policy.md"
    assert citation["snippet"] and citation["headingPath"] not in citation["snippet"]


def test_an_empty_retrieval_still_produces_a_valid_question():
    question = build_messages([], [], "who is the president")[-1]["content"]
    assert "no documentation matched" in question


# --------------------------------------------------------------------------- the loop

async def test_d14_a_refusal_is_handled_before_content_is_touched():
    """On a refusal `content` is empty; content[0] would raise IndexError."""
    client = fake_client(response([], stop_reason="refusal"))
    result = await Assistant(client=client).answer("...", [hit()], [], PRINCIPAL)
    assert result.stop_reason == "refusal"
    assert result.answer == REFUSAL_MESSAGE
    assert result.citations == []


async def test_a_plain_answer_comes_back_with_citations_and_usage():
    client = fake_client(response([text_block("The fee is BDT 30.00 [1].")]))
    result = await Assistant(client=client).answer("fee?", [hit()], [], PRINCIPAL)
    assert result.answer == "The fee is BDT 30.00 [1]."
    assert result.stop_reason == "end_turn"
    assert len(result.citations) == 1
    assert result.cache_read_input_tokens == 80
    assert result.latency_ms >= 0


async def test_d16_two_tools_in_one_turn_return_all_results_in_a_single_user_message():
    client = fake_client(
        response([tool_block("lookup_my_trips", {"limit": 2}, "toolu_a"),
                  tool_block("estimate_fare", {"pickup_latitude": 23.7, "pickup_longitude": 90.4,
                                               "dropoff_latitude": 23.8, "dropoff_longitude": 90.4},
                             "toolu_b")], stop_reason="tool_use"),
        response([text_block("Both done [1].")]))
    assistant = Assistant(client=client, backend=_stub_backend())
    result = await assistant.answer("...", [hit()], [], PRINCIPAL)

    second_request = client.messages.calls[1]["messages"]
    user_turns = [m for m in second_request if m["role"] == "user" and isinstance(m["content"], list)]
    assert len(user_turns) == 1, "all tool results must ride in one user message"
    assert len(user_turns[0]["content"]) == 2
    assert {b["tool_use_id"] for b in user_turns[0]["content"]} == {"toolu_a", "toolu_b"}
    assert len(result.tool_calls) == 2


async def test_the_full_assistant_content_is_echoed_back_not_just_the_text():
    """Appending only the text loses the tool_use blocks and the next request 400s."""
    blocks = [text_block("Let me look."), tool_block("lookup_my_trips", {})]
    client = fake_client(response(blocks, stop_reason="tool_use"),
                         response([text_block("Here you go [1].")]))
    await Assistant(client=client, backend=_stub_backend()).answer("...", [hit()], [], PRINCIPAL)
    echoed = client.messages.calls[1]["messages"][-2]
    assert echoed["role"] == "assistant"
    assert echoed["content"] is blocks


async def test_d15_the_tool_loop_is_capped_at_four_iterations():
    """The model asks for a tool forever; the loop must terminate and answer anyway."""
    forever = response([text_block("still working"), tool_block("lookup_my_trips", {})],
                       stop_reason="tool_use")
    client = fake_client(forever)
    result = await Assistant(client=client, backend=_stub_backend()).answer("...", [hit()], [], PRINCIPAL)
    assert len(client.messages.calls) == MAX_TOOL_ITERATIONS == 4
    assert result.stop_reason == "max_tool_iterations"
    assert result.answer == "still working"


async def test_a_failing_tool_is_marked_is_error_and_never_raises():
    client = fake_client(
        response([tool_block("lookup_trip_status", {"trip_id": "nope"})], stop_reason="tool_use"),
        response([text_block("I could not find that trip [1].")]))
    result = await Assistant(client=client, backend=_stub_backend()).answer("...", [hit()], [], PRINCIPAL)
    results_message = client.messages.calls[1]["messages"][-1]["content"][0]
    assert results_message["is_error"] is True
    assert json.loads(results_message["content"]) == {"error": "not_found"}
    assert result.tool_calls[0].ok is False


# --------------------------------------------------------------------------- streaming

async def test_streaming_emits_tokens_then_a_done_event():
    client = fake_client(response([text_block("The fee is BDT 30.00 [1].")]))
    events = [event async for event in
              Assistant(client=client).stream("fee?", [hit()], [], PRINCIPAL)]
    kinds = [name for name, _ in events]
    assert kinds[-1] == "done"
    assert kinds.count("token") > 1
    done = events[-1][1]
    assert done["stopReason"] == "end_turn"
    assert done["answer"].strip() == "The fee is BDT 30.00 [1]."
    assert done["usage"]["cacheReadInputTokens"] == 80


async def test_streaming_announces_tool_calls_before_and_after_running_them():
    client = fake_client(
        response([tool_block("lookup_my_trips", {})], stop_reason="tool_use"),
        response([text_block("Your last trip cost BDT 240.80 [1].")]))
    events = [event async for event in
              Assistant(client=client, backend=_stub_backend()).stream("cost?", [hit()], [], PRINCIPAL)]
    tool_events = [data for name, data in events if name == "tool"]
    assert tool_events[0] == {"name": "lookup_my_trips", "status": "running"}
    assert tool_events[1]["status"] in {"ok", "error"}
    assert events[-1][0] == "done"


async def test_streaming_handles_a_refusal_without_an_index_error():
    client = fake_client(response([], stop_reason="refusal"))
    events = [event async for event in
              Assistant(client=client).stream("...", [hit()], [], PRINCIPAL)]
    assert events[-1][1]["stopReason"] == "refusal"
    assert REFUSAL_MESSAGE in events[-1][1]["answer"]


def _stub_backend():
    import httpx
    import mock_backend
    from app.tools import BackendClient
    return BackendClient(base_url="http://backend", transport=httpx.ASGITransport(app=mock_backend.app))


@pytest.mark.live
@pytest.mark.skipif(not has_live_key(), reason="needs a real API key")
async def test_one_tiny_live_call_catches_contract_drift():
    """Opt-in: a single real call so a model contract change is eventually caught,
    without making CI cost money or flake. Asserts on structure, never on wording.
    Runs against whichever provider is configured."""
    from app.llm import build_client
    result = await Assistant(client=build_client()).answer(
        "What is the cancellation fee?", [hit()], [], PRINCIPAL)
    assert result.stop_reason in {"end_turn", "max_tokens", "refusal", "max_tool_iterations"}
    assert isinstance(result.answer, str) and result.answer


# --------------------------------------------------------------------------- output shape

def test_full_width_citation_brackets_are_normalised_to_ascii():
    """Some models cite with 【1】 whatever the prompt asks. The contract and the
    frontend both expect [1], so it is fixed on the way out."""
    from app.generation import normalise
    assert normalise("The fee is BDT 50.00 【1】.") == "The fee is BDT 50.00 [1]."
    assert normalise("〔2〕") == "[2]"


def test_normalising_leaves_an_already_correct_answer_alone():
    from app.generation import normalise
    assert normalise("The fee is BDT 50.00 [1].") == "The fee is BDT 50.00 [1]."
    assert normalise("") == ""


async def test_the_answer_is_normalised_on_the_non_streaming_path():
    client = fake_client(response([text_block("The fee is BDT 50.00 【1】.")]))
    result = await Assistant(client=client).answer("fee?", [hit()], [], PRINCIPAL)
    assert result.answer == "The fee is BDT 50.00 [1]."


async def test_the_answer_is_normalised_token_by_token_on_the_streaming_path():
    """A one-to-one character map, so applying it per token cannot split a replacement."""
    client = fake_client(response([text_block("BDT 50.00 【1】.")]))
    events = [e async for e in Assistant(client=client).stream("fee?", [hit()], [], PRINCIPAL)]
    streamed = "".join(d["text"] for name, d in events if name == "token")
    assert "【" not in streamed and "[1]" in streamed
    assert events[-1][1]["answer"] == streamed
