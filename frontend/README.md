# Pathayam frontend

Next.js 14 (App Router), TypeScript strict, Tailwind. Port **3000**.

```bash
npm install
cp .env.example .env.local
npm run dev
```

`NEXT_PUBLIC_API_BASE` is the entire switch between backends — `http://localhost:8090`
for the mock, `http://localhost:8080` for the gateway after integration. No other module
builds a base URL. It is inlined into the client bundle at build time, so the Docker
image takes it as a build argument rather than a runtime variable.

`NEXT_PUBLIC_ASSISTANT_BASE` is where the `/assistant` routes live. It defaults to
`NEXT_PUBLIC_API_BASE`, which is right once the gateway fronts the RAG service. Running
Package D on its own, the mock backend has no `/assistant` routes at all, so point it at
the RAG service directly (`http://localhost:8000`) or the chat drawer 404s.

## Tests

```bash
npm test          # 137 Vitest + Testing Library tests
npm run e2e       # 12 Playwright tests, desktop and mobile
npm run build     # production build, must be clean
npm run typecheck
```

Playwright starts the mock backend and the dev server itself. Each test resets the
mock's state first (`POST /__test__/reset`) — the mock keeps state in process memory and
accepting an offer consumes it, so without the reset the tests would depend on the order
they run in.

The assistant e2e test serves a canned SSE response through `page.route` rather than
calling the RAG service. The service needs an LLM API key and costs money per call;
everything downstream of the wire — frame parsing, the reducer, the citation chips — is
the real code path in a real browser.

## Design notes

### Money never becomes a number

The server sends `"244.60"`. `formatMoney` parses a copy purely to hand it to
`Intl.NumberFormat` and the parsed value never leaves that function, so no float can
round-trip back into an outgoing request body as `244.6000000000001`. Sums are done in
paisa (`sumMoney`) for the same reason. A Playwright test asserts every fare in the
rendered history matches `BDT 1,234.50` and contains no five-digit run.

### Every response is parsed at the boundary

`api.ts` runs each payload through a `zod` schema before it reaches a component. When
the real backend differs from the mock during integration week, the result is a
`SchemaError` naming the field, surfaced in the error state — not `undefined` five
components deep. Extra unknown fields are tolerated, so an additive change on the server
cannot break the app.

### One refresh, never a loop

A 401 triggers exactly one refresh and one replay. The refresh call itself is marked
`skipRefresh`, so a failing refresh cannot recurse; if the replay is still 401 the tokens
are cleared and the app redirects to `/login`. The test asserts the exact call count,
because "no infinite loop" is only meaningful as a number.

### Token storage — a demo-grade choice

The access token is kept in memory; only the refresh token is mirrored to
`localStorage` so a page reload does not sign the user out. `localStorage` is readable by
any script on the origin. The production answer is an httpOnly, `SameSite=Strict` cookie
issued by the gateway. This is a deliberate, time-boxed trade-off rather than an
oversight.

### The chat reducer is total

Every SSE event kind, in any order, and both abnormal endings map to a defined state: a
stream that stops without `done` finalises whatever arrived rather than spinning
forever, and one that stops having produced nothing becomes a retryable error. Closing
the drawer aborts the fetch, so a stream nobody is reading is not left running.

### Accessibility

Real `<button>` elements, labels tied to inputs, a visible focus ring on everything
focusable, `aria-current` on the active nav link, and `aria-live="polite"` on the
assistant's answer. While tokens arrive the streaming text is `aria-hidden` and a status
line announces that the assistant is answering — a screen reader hears the finished
answer once, not one fragment at a time.
