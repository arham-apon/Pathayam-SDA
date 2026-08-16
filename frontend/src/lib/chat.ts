/**
 * Chat streaming: a pure reducer plus the fetch-based SSE client that feeds it.
 *
 * EventSource cannot POST, so the stream is read off `fetch` and framed here. The
 * reducer is deliberately separate and total — every event kind, in any order, and the
 * two abnormal endings (a stream that stops without `done`, and an `error` frame) map
 * to a defined state. A UI that only handles the happy path spins forever on a dropped
 * connection.
 */
import type { Citation } from "./schemas";
import { ASSISTANT_BASE } from "./api";
import { getAccessToken, getSession } from "./auth";

export type ChatStatus = "idle" | "streaming" | "done" | "error";

export type ToolActivity = { name: string; status: string; durationMs?: number };

export type ChatState = {
  status: ChatStatus;
  answer: string;
  citations: Citation[];
  toolCalls: ToolActivity[];
  conversationId: string | null;
  messageId: string | null;
  stopReason: string | null;
  error: string | null;
};

export type StreamEvent =
  | { type: "start"; data: { conversationId: string; messageId: string } }
  | { type: "retrieval"; data: { citations: Citation[] } }
  | { type: "tool"; data: ToolActivity }
  | { type: "token"; data: { text: string } }
  /** The server retracted what it already streamed — sent when the outgoing guard
   *  catches the answer reciting the system prompt. Replaces, never appends. */
  | { type: "replace"; data: { text: string } }
  | { type: "done"; data: { stopReason: string } }
  | { type: "error"; data: { error: string; message: string } }
  /** The connection ended. Whether a `done` arrived first is the reducer's problem. */
  | { type: "closed" }
  | { type: "reset"; data?: { conversationId: string | null } };

export const initialChatState: ChatState = {
  status: "idle",
  answer: "",
  citations: [],
  toolCalls: [],
  conversationId: null,
  messageId: null,
  stopReason: null,
  error: null,
};

export function chatReducer(state: ChatState, event: StreamEvent): ChatState {
  switch (event.type) {
    case "reset":
      return {
        ...initialChatState,
        status: "streaming",
        conversationId: event.data?.conversationId ?? state.conversationId,
      };
    case "start":
      return {
        ...state,
        status: "streaming",
        conversationId: event.data.conversationId,
        messageId: event.data.messageId,
      };
    case "retrieval":
      // Citations may arrive after the first token if a proxy reorders frames; taking
      // them whenever they show up is strictly better than dropping them.
      return { ...state, citations: event.data.citations };
    case "tool":
      return { ...state, toolCalls: mergeTool(state.toolCalls, event.data) };
    case "token":
      return { ...state, status: "streaming", answer: state.answer + event.data.text };
    case "replace":
      return { ...state, answer: event.data.text, citations: [] };
    case "done":
      return { ...state, status: "done", stopReason: event.data.stopReason };
    case "error":
      return { ...state, status: "error", error: event.data.message || event.data.error };
    case "closed":
      // D43: the stream ended without a `done`. Finalise what arrived rather than
      // leaving the spinner running. A close with nothing at all is an error.
      if (state.status === "done" || state.status === "error") return state;
      return state.answer
        ? { ...state, status: "done", stopReason: state.stopReason ?? "incomplete" }
        : { ...state, status: "error", error: "The assistant stopped responding. Try again." };
    default:
      return state;
  }
}

function mergeTool(existing: ToolActivity[], incoming: ToolActivity): ToolActivity[] {
  const index = existing.findIndex((tool) => tool.name === incoming.name);
  if (index === -1) return [...existing, incoming];
  const next = [...existing];
  next[index] = { ...next[index], ...incoming };
  return next;
}

/** Split a raw SSE buffer into complete frames, returning the unconsumed remainder. */
export function parseFrames(buffer: string): { events: StreamEvent[]; rest: string } {
  const events: StreamEvent[] = [];
  const parts = buffer.split("\n\n");
  const rest = parts.pop() ?? "";
  for (const frame of parts) {
    let name = "message";
    const dataLines: string[] = [];
    for (const line of frame.split("\n")) {
      if (line.startsWith("event:")) name = line.slice(6).trim();
      else if (line.startsWith("data:")) dataLines.push(line.slice(5).trim());
    }
    if (dataLines.length === 0) continue;
    try {
      events.push({ type: name, data: JSON.parse(dataLines.join("\n")) } as StreamEvent);
    } catch {
      // A truncated frame is dropped rather than tearing down the whole stream.
    }
  }
  return { events, rest };
}

export type StreamOptions = {
  message: string;
  conversationId: string | null;
  signal: AbortSignal;
  onEvent: (event: StreamEvent) => void;
};

/**
 * POSTs to /assistant/chat/stream and pushes each frame to `onEvent`. Always ends with
 * exactly one `closed` event, including when the caller aborts — that is what releases
 * the UI from its streaming state when the drawer is closed mid-answer.
 */
export async function streamChat({ message, conversationId, signal, onEvent }: StreamOptions): Promise<void> {
  const session = getSession();
  try {
    const response = await fetch(`${ASSISTANT_BASE}/assistant/chat/stream`, {
      method: "POST",
      signal,
      headers: {
        "Content-Type": "application/json",
        Accept: "text/event-stream",
        ...(getAccessToken() ? { Authorization: `Bearer ${getAccessToken()}` } : {}),
        ...(session ? { "X-User-Id": session.userId, "X-User-Roles": session.roles.join(",") } : {}),
      },
      body: JSON.stringify({ message, conversationId }),
    });

    if (!response.ok || !response.body) {
      onEvent({
        type: "error",
        data: { error: "UPSTREAM_UNAVAILABLE", message: "The assistant is unavailable right now." },
      });
      return;
    }

    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      const { events, rest } = parseFrames(buffer);
      buffer = rest;
      events.forEach(onEvent);
    }
  } catch (error) {
    if ((error as Error)?.name !== "AbortError") {
      onEvent({
        type: "error",
        data: { error: "NETWORK", message: "Lost connection to the assistant." },
      });
    }
  } finally {
    onEvent({ type: "closed" });
  }
}
