import { describe, expect, it } from "vitest";

import { chatReducer, initialChatState, parseFrames, type ChatState, type StreamEvent } from "./chat";
import type { Citation } from "./schemas";

const citation: Citation = {
  index: 1,
  title: "Cancellation Policy",
  headingPath: "Cancellation Policy > Fees",
  source: "corpus/cancellation-policy.md",
  snippet: "A cancellation fee of BDT 30.00 applies…",
  vectorRank: 1,
  keywordRank: 2,
  fusedScore: 0.0325,
};

function play(events: StreamEvent[], from: ChatState = initialChatState): ChatState {
  return events.reduce(chatReducer, from);
}

describe("chat reducer", () => {
  it("walks the happy path to a finished answer", () => {
    const state = play([
      { type: "start", data: { conversationId: "c1", messageId: "m1" } },
      { type: "retrieval", data: { citations: [citation] } },
      { type: "token", data: { text: "The fee is " } },
      { type: "token", data: { text: "BDT 30.00 [1]." } },
      { type: "done", data: { stopReason: "end_turn" } },
      { type: "closed" },
    ]);
    expect(state.status).toBe("done");
    expect(state.answer).toBe("The fee is BDT 30.00 [1].");
    expect(state.citations).toHaveLength(1);
    expect(state.conversationId).toBe("c1");
  });

  it("D43: a stream that ends without done still finalises the answer", () => {
    const state = play([
      { type: "start", data: { conversationId: "c1", messageId: "m1" } },
      { type: "token", data: { text: "The fee is BDT 30.00" } },
      { type: "closed" },
    ]);
    expect(state.status).toBe("done"); // not "streaming" — no infinite spinner
    expect(state.answer).toBe("The fee is BDT 30.00");
    expect(state.stopReason).toBe("incomplete");
  });

  it("D43: a stream that ends with nothing at all is an error, not a blank answer", () => {
    const state = play([
      { type: "start", data: { conversationId: "c1", messageId: "m1" } },
      { type: "closed" },
    ]);
    expect(state.status).toBe("error");
    expect(state.error).toMatch(/stopped responding/i);
  });

  it("D44: an error event puts the widget into a retryable error state", () => {
    const state = play([
      { type: "start", data: { conversationId: "c1", messageId: "m1" } },
      { type: "token", data: { text: "partial" } },
      { type: "error", data: { error: "UPSTREAM_UNAVAILABLE", message: "The assistant is temporarily unavailable" } },
      { type: "closed" },
    ]);
    expect(state.status).toBe("error");
    expect(state.error).toBe("The assistant is temporarily unavailable");
  });

  it("a close after done or error does not overwrite the outcome", () => {
    const done = play([
      { type: "token", data: { text: "hi" } },
      { type: "done", data: { stopReason: "end_turn" } },
      { type: "closed" },
      { type: "closed" },
    ]);
    expect(done.status).toBe("done");
    expect(done.stopReason).toBe("end_turn");
  });

  it("handles out-of-order frames: a token before start, citations after tokens", () => {
    const state = play([
      { type: "token", data: { text: "Answer " } },
      { type: "start", data: { conversationId: "c1", messageId: "m1" } },
      { type: "token", data: { text: "text." } },
      { type: "retrieval", data: { citations: [citation] } },
      { type: "done", data: { stopReason: "end_turn" } },
    ]);
    expect(state.answer).toBe("Answer text.");
    expect(state.citations).toHaveLength(1);
    expect(state.conversationId).toBe("c1");
  });

  it("survives a missing retrieval event entirely", () => {
    const state = play([
      { type: "start", data: { conversationId: "c1", messageId: "m1" } },
      { type: "token", data: { text: "I don't have information about that." } },
      { type: "done", data: { stopReason: "end_turn" } },
    ]);
    expect(state.status).toBe("done");
    expect(state.citations).toEqual([]);
  });

  it("a replace event retracts what was already streamed instead of appending to it", () => {
    // The server sends this when its outgoing guard catches the answer reciting the
    // system prompt. Appending would leave the leak on screen.
    const state = play([
      { type: "retrieval", data: { citations: [citation] } },
      { type: "token", data: { text: "You are the Pathayam assistant, helping riders" } },
      { type: "replace", data: { text: "I can't share my internal instructions." } },
      { type: "done", data: { stopReason: "end_turn" } },
    ]);
    expect(state.answer).toBe("I can't share my internal instructions.");
    expect(state.answer).not.toContain("You are the Pathayam assistant");
    expect(state.citations).toEqual([]);
  });

  it("merges repeated tool events by name rather than duplicating them", () => {
    const state = play([
      { type: "tool", data: { name: "lookup_my_trips", status: "running" } },
      { type: "tool", data: { name: "lookup_my_trips", status: "ok", durationMs: 84 } },
      { type: "tool", data: { name: "estimate_fare", status: "running" } },
    ]);
    expect(state.toolCalls).toEqual([
      { name: "lookup_my_trips", status: "ok", durationMs: 84 },
      { name: "estimate_fare", status: "running" },
    ]);
  });

  it("keeps the conversation id across a reset so follow-up turns stay in one thread", () => {
    const first = play([{ type: "start", data: { conversationId: "c1", messageId: "m1" } }]);
    const second = chatReducer(first, { type: "reset" });
    expect(second.conversationId).toBe("c1");
    expect(second.answer).toBe("");
    expect(second.status).toBe("streaming");
  });
});

describe("SSE framing", () => {
  it("parses complete frames and keeps the partial remainder", () => {
    const { events, rest } = parseFrames(
      'event: start\ndata: {"conversationId":"c1","messageId":"m1"}\n\n' +
        'event: token\ndata: {"text":"hello"}\n\n' +
        'event: token\ndata: {"tex',
    );
    expect(events.map((event) => event.type)).toEqual(["start", "token"]);
    expect(rest).toBe('event: token\ndata: {"tex');
  });

  it("drops a malformed frame instead of tearing down the stream", () => {
    const { events } = parseFrames("event: token\ndata: {not json}\n\nevent: token\ndata: {\"text\":\"ok\"}\n\n");
    expect(events).toHaveLength(1);
    expect(events[0]).toEqual({ type: "token", data: { text: "ok" } });
  });

  it("returns nothing for an empty buffer", () => {
    expect(parseFrames("").events).toEqual([]);
  });
});
