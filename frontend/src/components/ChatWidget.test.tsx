import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import { ChatWidget } from "./ChatWidget";

const CITATION = {
  index: 1,
  title: "Cancellation Policy",
  headingPath: "Cancellation Policy > Fees",
  source: "corpus/cancellation-policy.md",
  snippet: "A cancellation fee of BDT 30.00 applies once the driver has arrived.",
  vectorRank: 1,
  keywordRank: 2,
  fusedScore: 0.0325,
};

const FRAMES = [
  'event: start\ndata: {"conversationId":"c1","messageId":"m1"}\n\n',
  `event: retrieval\ndata: ${JSON.stringify({ citations: [CITATION] })}\n\n`,
  'event: token\ndata: {"text":"The fee is "}\n\n',
  'event: token\ndata: {"text":"BDT 30.00 [1]."}\n\n',
  'event: done\ndata: {"stopReason":"end_turn","usage":{},"toolCalls":[]}\n\n',
];

/** A Response whose body streams `frames`, optionally staying open until aborted. */
function sseResponse(frames: string[], signal?: AbortSignal, hold = false): Response {
  const encoder = new TextEncoder();
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      frames.forEach((frame) => controller.enqueue(encoder.encode(frame)));
      if (hold) {
        signal?.addEventListener("abort", () => controller.error(new DOMException("Aborted", "AbortError")));
      } else {
        controller.close();
      }
    },
  });
  return new Response(body, { status: 200, headers: { "Content-Type": "text/event-stream" } });
}

async function ask(user: ReturnType<typeof userEvent.setup>, question = "what is the cancellation fee?") {
  await user.click(screen.getByRole("button", { name: /ask pathayam/i }));
  await user.type(screen.getByLabelText(/your question/i), question);
  await user.click(screen.getByRole("button", { name: /^send$/i }));
}

describe("ChatWidget", () => {
  it("streams an answer and renders citation chips", async () => {
    vi.stubGlobal("fetch", vi.fn().mockImplementation(() => Promise.resolve(sseResponse(FRAMES))));
    const user = userEvent.setup();
    render(<ChatWidget />);
    await ask(user);

    await waitFor(() => expect(screen.getByText("The fee is BDT 30.00 [1].")).toBeInTheDocument());
    expect(screen.getByRole("button", { name: /Cancellation Policy/ })).toBeInTheDocument();
  });

  it("D49: a citation chip expands to show the snippet and heading path", async () => {
    vi.stubGlobal("fetch", vi.fn().mockImplementation(() => Promise.resolve(sseResponse(FRAMES))));
    const user = userEvent.setup();
    render(<ChatWidget />);
    await ask(user);

    const chip = await screen.findByRole("button", { name: /Cancellation Policy/ });
    expect(chip).toHaveAttribute("aria-expanded", "false");
    expect(screen.queryByText(CITATION.snippet)).not.toBeInTheDocument();

    await user.click(chip);
    expect(chip).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByText(CITATION.snippet)).toBeInTheDocument();
    expect(screen.getByText("Cancellation Policy > Fees")).toBeInTheDocument();
    expect(screen.getByText("corpus/cancellation-policy.md")).toBeInTheDocument();
  });

  it("D50: the finished answer sits in a polite live region, not every token", async () => {
    vi.stubGlobal("fetch", vi.fn().mockImplementation(() => Promise.resolve(sseResponse(FRAMES))));
    const user = userEvent.setup();
    const { container } = render(<ChatWidget />);
    await ask(user);

    await waitFor(() => expect(screen.getByText("The fee is BDT 30.00 [1].")).toBeInTheDocument());
    const live = container.querySelector('[aria-live="polite"]');
    expect(live).toBeTruthy();
    expect(live).toHaveTextContent("The fee is BDT 30.00 [1].");
    // The token-by-token region is hidden from assistive technology, so a screen
    // reader hears the answer once rather than one fragment at a time.
    expect(live?.getAttribute("aria-atomic")).toBe("true");
  });

  it("D44: an error frame shows a retry button", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockImplementation(() =>
        Promise.resolve(
          sseResponse([
            'event: start\ndata: {"conversationId":"c1","messageId":"m1"}\n\n',
            'event: error\ndata: {"error":"UPSTREAM_UNAVAILABLE","message":"The assistant is temporarily unavailable"}\n\n',
          ]),
        ),
      ),
    );
    const user = userEvent.setup();
    render(<ChatWidget />);
    await ask(user);

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("The assistant is temporarily unavailable");
    expect(screen.getByRole("button", { name: /retry/i })).toBeInTheDocument();
  });

  it("D43: a stream that stops without done still settles instead of spinning", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockImplementation(() =>
        Promise.resolve(
          sseResponse([
            'event: start\ndata: {"conversationId":"c1","messageId":"m1"}\n\n',
            'event: token\ndata: {"text":"The fee is BDT 30.00"}\n\n',
          ]),
        ),
      ),
    );
    const user = userEvent.setup();
    render(<ChatWidget />);
    await ask(user);

    await waitFor(() => expect(screen.getByText("The fee is BDT 30.00")).toBeInTheDocument());
    expect(screen.getByRole("button", { name: /^send$/i })).toBeEnabled();
  });

  it("D45: closing the drawer mid-stream aborts the request", async () => {
    let captured: AbortSignal | undefined;
    vi.stubGlobal(
      "fetch",
      vi.fn().mockImplementation((_url: string, init: RequestInit) => {
        captured = init.signal ?? undefined;
        return Promise.resolve(sseResponse(FRAMES.slice(0, 3), captured, true));
      }),
    );
    const user = userEvent.setup();
    render(<ChatWidget />);
    await ask(user);

    await waitFor(() => expect(captured).toBeDefined());
    expect(captured?.aborted).toBe(false);

    await user.click(screen.getByRole("button", { name: /close assistant/i }));
    await waitFor(() => expect(captured?.aborted).toBe(true));
  });

  it("posts the message and the conversation id to the streaming endpoint", async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(sseResponse(FRAMES)));
    vi.stubGlobal("fetch", fetchMock);
    const user = userEvent.setup();
    render(<ChatWidget />);
    await ask(user);

    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toContain("/assistant/chat/stream");
    expect(JSON.parse(init.body as string)).toEqual({
      message: "what is the cancellation fee?",
      conversationId: null,
    });
  });
});
