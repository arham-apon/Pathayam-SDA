"use client";

import { useCallback, useEffect, useReducer, useRef, useState } from "react";

import { chatReducer, initialChatState, streamChat } from "@/lib/chat";
import type { Citation } from "@/lib/schemas";

export function ChatWidget() {
  const [open, setOpen] = useState(false);
  const [question, setQuestion] = useState("");
  const [state, dispatch] = useReducer(chatReducer, initialChatState);
  const [lastAsked, setLastAsked] = useState("");
  const controller = useRef<AbortController | null>(null);

  const abort = useCallback(() => {
    controller.current?.abort();
    controller.current = null;
  }, []);

  // Closing the drawer mid-stream aborts the fetch. Without this the connection stays
  // open and keeps billing tokens nobody will read.
  useEffect(() => {
    if (!open) abort();
  }, [open, abort]);
  useEffect(() => abort, [abort]);

  const ask = useCallback(
    async (text: string) => {
      const trimmed = text.trim();
      if (!trimmed || state.status === "streaming") return;
      setLastAsked(trimmed);
      setQuestion("");
      abort();
      const next = new AbortController();
      controller.current = next;
      dispatch({ type: "reset", data: { conversationId: state.conversationId } });
      await streamChat({
        message: trimmed,
        conversationId: state.conversationId,
        signal: next.signal,
        onEvent: (event) => dispatch(event),
      });
    },
    [abort, state.conversationId, state.status],
  );

  return (
    <>
      <button
        type="button"
        onClick={() => setOpen((value) => !value)}
        aria-expanded={open}
        aria-controls="assistant-drawer"
        className="fixed bottom-4 right-4 z-40 rounded-full bg-brand px-5 py-3 text-sm font-semibold text-white shadow-lg hover:bg-brand-dark"
      >
        {open ? "Close assistant" : "Ask Pathayam"}
      </button>

      {open ? (
        <aside
          id="assistant-drawer"
          role="dialog"
          aria-label="Pathayam assistant"
          className="fixed bottom-20 right-4 z-40 flex max-h-[70vh] w-[min(24rem,calc(100vw-2rem))] flex-col rounded-xl border border-slate-200 bg-white shadow-2xl"
        >
          <div className="flex-1 space-y-3 overflow-y-auto p-4">
            {lastAsked ? (
              <p className="ml-auto w-fit max-w-full rounded-lg bg-brand-light px-3 py-2 text-sm text-slate-800">
                {lastAsked}
              </p>
            ) : (
              <p className="text-sm text-slate-500">
                Ask about fares, cancellations, safety or your own trips.
              </p>
            )}

            {/* While tokens are arriving the text is aria-hidden and a status line does
                the announcing, so a screen reader is not read every fragment. The
                completed answer is announced once, politely. */}
            {state.status === "streaming" ? (
              <p className="text-sm text-slate-800" aria-hidden="true">
                {state.answer}
                <span className="ml-1 animate-pulse">▍</span>
              </p>
            ) : null}

            <div aria-live="polite" aria-atomic="true">
              {state.status === "streaming" ? (
                <span className="sr-only">The assistant is answering.</span>
              ) : null}
              {state.status === "done" ? (
                <p className="whitespace-pre-wrap text-sm text-slate-800">{state.answer}</p>
              ) : null}
              {state.status === "error" ? (
                <div role="alert" className="rounded-md border border-red-200 bg-red-50 p-3 text-sm text-red-800">
                  <p>{state.error}</p>
                  <button type="button" className="btn-secondary mt-2" onClick={() => void ask(lastAsked)}>
                    Retry
                  </button>
                </div>
              ) : null}
            </div>

            {state.toolCalls.length > 0 ? (
              <ul className="flex flex-wrap gap-1 text-xs text-slate-500">
                {state.toolCalls.map((tool) => (
                  <li key={tool.name} className="rounded bg-slate-100 px-2 py-0.5">
                    {tool.name} · {tool.status}
                  </li>
                ))}
              </ul>
            ) : null}

            {state.citations.length > 0 ? <Citations citations={state.citations} /> : null}
          </div>

          <form
            className="flex gap-2 border-t border-slate-200 p-3"
            onSubmit={(event) => {
              event.preventDefault();
              void ask(question);
            }}
          >
            <label className="sr-only" htmlFor="assistant-question">
              Your question
            </label>
            <input
              id="assistant-question"
              className="field"
              value={question}
              maxLength={2000}
              placeholder="What is the cancellation fee?"
              onChange={(event) => setQuestion(event.target.value)}
            />
            <button type="submit" className="btn-primary" disabled={state.status === "streaming"}>
              Send
            </button>
          </form>
        </aside>
      ) : null}
    </>
  );
}

export function Citations({ citations }: { citations: Citation[] }) {
  const [expanded, setExpanded] = useState<number | null>(null);
  return (
    <div className="space-y-2">
      <ul className="flex flex-wrap gap-1">
        {citations.map((citation) => (
          <li key={citation.index}>
            <button
              type="button"
              aria-expanded={expanded === citation.index}
              onClick={() => setExpanded(expanded === citation.index ? null : citation.index)}
              className="rounded-full border border-brand/40 bg-brand-light px-2 py-0.5 text-xs font-medium text-brand-dark"
            >
              [{citation.index}] {citation.title}
            </button>
          </li>
        ))}
      </ul>
      {citations
        .filter((citation) => citation.index === expanded)
        .map((citation) => (
          <div key={citation.index} className="rounded-md bg-slate-50 p-2 text-xs text-slate-600">
            <p className="font-medium text-slate-700">{citation.headingPath}</p>
            <p className="mt-1">{citation.snippet}</p>
            <p className="mt-1 text-slate-400">{citation.source}</p>
          </div>
        ))}
    </div>
  );
}
