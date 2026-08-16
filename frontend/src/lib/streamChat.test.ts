/**
 * The SSE client half of chat.ts. The reducer is covered in chat.test.ts; what is
 * pinned here is the wire: where the request goes, what identity it carries, and that
 * every ending — clean, aborted, failed, torn — produces exactly one `closed` event.
 */
import { beforeEach, describe, expect, it, vi } from "vitest";

import { ASSISTANT_BASE } from "./api";
import { setTokens } from "./auth";
import { streamChat, type StreamEvent } from "./chat";

const SESSION = { userId: "11111111-1111-4111-8111-111111111111", roles: ["RIDER"] };

function sseResponse(body: string, status = 200): Response {
  return new Response(body, { status, headers: { "Content-Type": "text/event-stream" } });
}

/** A body that arrives in pieces, so frame reassembly across chunks is exercised. */
function chunkedResponse(chunks: string[]): Response {
  const encoder = new TextEncoder();
  return new Response(
    new ReadableStream({
      start(controller) {
        chunks.forEach((chunk) => controller.enqueue(encoder.encode(chunk)));
        controller.close();
      },
    }),
    { status: 200, headers: { "Content-Type": "text/event-stream" } },
  );
}

/** The parameters are named so the recorded calls keep their [url, init] shape. */
function stubFetch(reply: Response | (() => Promise<Response>)) {
  const mock = vi.fn(async (_url: RequestInfo | URL, _init?: RequestInit): Promise<Response> =>
    typeof reply === "function" ? reply() : reply,
  );
  vi.stubGlobal("fetch", mock);
  return mock;
}

async function collect(reply: Response | (() => Promise<Response>), message = "hi") {
  const fetchMock = stubFetch(reply);
  const events: StreamEvent[] = [];
  await streamChat({
    message,
    conversationId: null,
    signal: new AbortController().signal,
    onEvent: (event) => events.push(event),
  });
  return { events, fetchMock };
}

beforeEach(() => {
  setTokens("access-abc", "refresh-xyz", SESSION);
});

describe("streamChat request", () => {
  it("posts to the assistant host, not the platform API host", async () => {
    const { fetchMock } = await collect(sseResponse(""));
    expect(fetchMock.mock.calls[0][0]).toBe(`${ASSISTANT_BASE}/assistant/chat/stream`);
  });

  it("sends the message, the conversation id and the identity headers", async () => {
    const fetchMock = stubFetch(sseResponse(""));
    await streamChat({
      message: "what is the cancellation fee?",
      conversationId: "c-1",
      signal: new AbortController().signal,
      onEvent: () => {},
    });
    const init = fetchMock.mock.calls[0][1] as RequestInit;
    expect(init.method).toBe("POST");
    expect(JSON.parse(init.body as string)).toEqual({
      message: "what is the cancellation fee?",
      conversationId: "c-1",
    });
    const headers = init.headers as Record<string, string>;
    expect(headers.Authorization).toBe("Bearer access-abc");
    expect(headers["X-User-Id"]).toBe(SESSION.userId);
    expect(headers.Accept).toBe("text/event-stream");
  });
});

describe("streamChat framing", () => {
  it("emits every frame in order and ends with exactly one closed", async () => {
    const { events } = await collect(
      sseResponse(
        'event: start\ndata: {"conversationId":"c1","messageId":"m1"}\n\n' +
          'event: token\ndata: {"text":"BDT 30.00"}\n\n' +
          'event: done\ndata: {"stopReason":"end_turn"}\n\n',
      ),
    );
    expect(events.map((e) => e.type)).toEqual(["start", "token", "done", "closed"]);
    expect(events.filter((e) => e.type === "closed")).toHaveLength(1);
  });

  it("reassembles a frame split across two network chunks", async () => {
    const { events } = await collect(
      chunkedResponse(['event: token\ndata: {"te', 'xt":"split"}\n\n', "event: done\ndata: {}\n\n"]),
    );
    expect(events[0]).toEqual({ type: "token", data: { text: "split" } });
  });

  it("drops a truncated trailing frame rather than tearing the stream down", async () => {
    const { events } = await collect(
      sseResponse('event: token\ndata: {"text":"ok"}\n\nevent: token\ndata: {"text":'),
    );
    expect(events.map((e) => e.type)).toEqual(["token", "closed"]);
  });

  it("emits closed for an empty body", async () => {
    const { events } = await collect(sseResponse(""));
    expect(events.map((e) => e.type)).toEqual(["closed"]);
  });
});

describe("streamChat failure endings", () => {
  it("reports a non-2xx as an error frame, then closes", async () => {
    const { events } = await collect(sseResponse("nope", 503));
    expect(events.map((e) => e.type)).toEqual(["error", "closed"]);
    expect(events[0]).toMatchObject({ data: { error: "UPSTREAM_UNAVAILABLE" } });
  });

  it("reports a transport failure as an error frame, then closes", async () => {
    const { events } = await collect(async () => {
      throw new TypeError("Failed to fetch");
    });
    expect(events.map((e) => e.type)).toEqual(["error", "closed"]);
    expect(events[0]).toMatchObject({ data: { error: "NETWORK" } });
  });

  it("an abort closes without an error — the drawer was shut on purpose", async () => {
    const controller = new AbortController();
    vi.stubGlobal("fetch", async () => {
      const error = new Error("aborted");
      error.name = "AbortError";
      throw error;
    });
    const events: StreamEvent[] = [];
    controller.abort();
    await streamChat({
      message: "hi",
      conversationId: null,
      signal: controller.signal,
      onEvent: (event) => events.push(event),
    });
    expect(events.map((e) => e.type)).toEqual(["closed"]);
  });

  it("a 200 with no readable body is an error, not a silent success", async () => {
    const { events } = await collect(new Response(null, { status: 200 }));
    expect(events.map((e) => e.type)).toEqual(["error", "closed"]);
  });
});
