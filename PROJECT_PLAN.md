# Pathayam — Project Plan

**Course:** SWE 4602 — Software Design & Architecture
**Project:** Pathayam — an event-driven, microservice ride-sharing platform with an AI assistant (RAG)

| Name | Student ID | Work package |
|---|---|---|
| Abidur Rahman Asig | 220042152 | **A — Platform Edge & Identity** (Service Registry, API Gateway, Identity Service, Notification Service) |
| Arham Apon Utsho | 220042153 | **B — People & Live Tracking** (Rider Service, Driver Service, WebSocket location streaming) |
| Mustain Billah Taj | 220042166 | **C — Ride Core** (Matching Service, Trip Service, Payment Service) |
| Arham Ibrahim Khan | 220042160 | **D — AI & Experience** (RAG Chatbot Service, Next.js Frontend) **+ final integration** |

Each package has its own file. Hand that one file to a code-generating assistant and it produces the whole package:

- [abidur_rahman_asig.md](abidur_rahman_asig.md)
- [arham_apon_utsho.md](arham_apon_utsho.md)
- [mustain_billah_taj.md](mustain_billah_taj.md)
- [arham_ibrahim_khan.md](arham_ibrahim_khan.md)
- [CONTRACTS.md](CONTRACTS.md) — the frozen cross-service contract (integrator's reference; each package file already embeds the slices it needs)

---

## 1. What Pathayam is

Pathayam is a ride-sharing backend built as nine independently deployable services plus a web client. A rider requests a ride, the system matches a nearby available driver, a trip is created and tracked through its lifecycle in real time, a fare is computed and settled, and both parties are notified and can rate each other.

On top of that baseline, Pathayam adds an **AI assistant**: a retrieval-augmented-generation (RAG) service that answers user questions about policies, fares, and *their own* trips. It chunks a document corpus, embeds the chunks as vectors, stores them in Postgres with `pgvector`, retrieves by hybrid (vector + keyword) search with reciprocal-rank fusion, and generates a cited, streamed answer with the Claude API — including tool calls into the platform for live data ("where is my driver?").

## 2. Why this is CV-worthy

The base proposal is a competent microservices exercise. These additions are the parts an interviewer will actually ask about:

| Feature | Owner | Why it matters |
|---|---|---|
| RAG pipeline: chunking, embeddings, `pgvector` HNSW, hybrid search + RRF, citations | D (Khan) | The single most in-demand backend-AI skill right now |
| LLM tool-calling scoped to the authenticated user (no cross-user data leakage) | D (Khan) | Shows you understand AI *security*, not just AI features |
| Streaming responses over SSE | D (Khan) | Real product behaviour, not a toy |
| Saga orchestration with compensation (trip ↔ payment) | C (Taj) | The canonical distributed-transaction interview question |
| Transactional outbox + idempotent consumers + dead-letter topic | B, C | Proves you know at-least-once delivery is not exactly-once |
| CQRS read models fed by RabbitMQ (Matching keeps its own driver projection) | C (Taj) | Removes synchronous coupling; the reason the system stays up |
| RS256 JWT with JWKS rotation + refresh-token rotation + header-spoofing defence | A (Asig) | Real auth, not `HS256` with a hardcoded secret |
| Resilience4j circuit breakers, retries, rate limiting at the edge | A (Asig) | Failure isolation |
| Optimistic locking to prevent double-assignment of a driver | C (Taj) | Shows you can reason about concurrency |
| WebSocket/STOMP live location streaming | B (Utsho) | Real-time systems experience |
| Testcontainers integration tests per service | all | Tests that actually exercise Postgres and RabbitMQ |
| Polyglot microservices (Java + Python) | D (Khan) | Demonstrates the actual point of service boundaries |

## 3. Technology stack

| Concern | Choice | Notes |
|---|---|---|
| Backend (8 services) | Java 21, Spring Boot 3.3.4, Maven | Pinned versions — see §7 |
| Spring Cloud | 2023.0.3 | Gateway, Eureka, OpenFeign, Resilience4j |
| AI service | Python 3.11, FastAPI, Uvicorn | Owner: D |
| Frontend | Next.js 14 (App Router), TypeScript, Tailwind CSS | Owner: D |
| Database | PostgreSQL 16, **one database per service** | Single container, 8 logical DBs |
| Vector store | `pgvector` 0.7+ extension on `pathayam_rag` | HNSW index, cosine distance |
| Messaging | RabbitMQ 3.13 (Management Plugin, AMQP 0-9-1) | 10 routing keys on `pathayam.events` exchange |
| Cache / rate limiting | Redis 7 | Used only by the API Gateway |
| Auth | JWT RS256 + JWKS endpoint | Refresh-token rotation |
| Real-time | WebSocket (STOMP over SockJS) | Driver location → rider |
| Migrations | Flyway | Every service, versioned SQL |
| Testing | JUnit 5, AssertJ, Testcontainers, Mockito; `pytest` for Python; Vitest + Playwright for frontend | |
| Observability | Spring Actuator, Micrometer, structured JSON logs with correlation IDs | |
| Packaging | Docker + Docker Compose | One `docker-compose.yml` at integration time |
| Maps | Leaflet + OpenStreetMap tiles | No API key required |
| LLM | Claude API, model `claude-opus-5` | See §8 for the exact API contract |

## 4. Architecture

```
                      ┌──────────────────────────┐
   Browser  ───────►  │  Next.js Frontend :3000  │  (D)
                      └──────────┬───────────────┘
                                 │ HTTPS / SSE / WebSocket
                      ┌──────────▼───────────────┐
                      │   API Gateway :8080      │  (A)
                      │  JWT verify, rate limit, │
                      │  correlation-id, CORS,   │
                      │  circuit breakers        │
                      └──┬───┬───┬───┬───┬───┬───┘
        ┌────────────────┘   │   │   │   │   └────────────────┐
        ▼                    ▼   ▼   ▼   ▼                    ▼
  Identity :8081      Rider :8083  Driver :8084       RAG Chatbot :8000
  Notification :8082  (B)          (B)                (D, Python)
  (A)                                                        │
        ▼                    ▼          ▼                     │
  Matching :8085     Trip :8086   Payment :8087               │
  (C)                (C)          (C)                         │
        └──────────────┬──────────────┘                       │
                       ▼                                      ▼
               RabbitMQ 3.13 (pathayam.events exchange)    pgvector (pathayam_rag)
                       │
               Eureka Service Registry :8761  (A)

  PostgreSQL 16 — 8 logical databases, one per service
  Redis 7 — gateway rate limiting only
```

**Communication rules (frozen):**

- **Synchronous (REST):** client → Gateway → service. Service-to-service synchronous calls are *forbidden* except the two documented in [CONTRACTS.md](CONTRACTS.md) §6, both of which have a fallback.
- **Asynchronous (RabbitMQ):** every cross-service state change. Producers publish to the `pathayam.events` topic exchange with a routing key equal to the event name; each consumer service has its own durable queue bound to that exchange. This is what makes the four packages independent.
- **Real-time (WebSocket):** driver location fan-out only.

## 5. Work division — and why it is dependency-free

Each package owns its services, its databases, its ports, and its tests. Nobody needs anybody else's code to build, run, or test.

Three mechanisms guarantee it:

1. **Frozen contracts, written up front.** Every REST path, JSON body, RabbitMQ topic, event schema, JWT claim set, error envelope, and money rule is fixed in this plan *before* anyone writes code. They are reproduced verbatim inside each package file, so nobody has to ask anyone else what a field is called.
2. **`dev` security mode.** Every service supports `pathayam.security.mode=dev`, which trusts `X-User-Id` / `X-User-Roles` headers directly instead of validating a JWT. So B, C, and D can run and test without A's Identity Service existing. In `docker-compose` the mode is `jwks` — real validation.
3. **Publish to the exchange, consume from your queue.** No consumer ever calls a producer. Each package tests its consumers by publishing canned events to an embedded/Testcontainers RabbitMQ exchange and asserting on what lands in the queue. Neither test needs the other team's service.

| Package | Owner | Services | Ports | Databases |
|---|---|---|---|---|
| A | Asig | Eureka, API Gateway, Identity, Notification | 8761, 8080, 8081, 8082 | `pathayam_identity`, `pathayam_notification` |
| B | Utsho | Rider, Driver (+ WebSocket tracking) | 8083, 8084 | `pathayam_rider`, `pathayam_driver` |
| C | Taj | Matching, Trip, Payment | 8085, 8086, 8087 | `pathayam_matching`, `pathayam_trip`, `pathayam_payment` |
| D | Khan | RAG Chatbot, Frontend | 8000, 3000 | `pathayam_rag` |

**Dependency matrix — every cell is `event` or `none`, never `build-time`:**

|  | needs A | needs B | needs C | needs D |
|---|---|---|---|---|
| **A** | — | none | consumes events (contract) | none |
| **B** | none (`dev` mode) | — | consumes events (contract) | none |
| **C** | none (`dev` mode) | consumes events (contract) | — | none |
| **D** | none (mock backend) | none (mock backend) | none (mock backend) | — |

## 6. Defects found in the original proposal, and how Pathayam fixes them

The user asked for a correctness check. These are real logical and implementation errors in the Uthao proposal, each with the fix that is baked into the contracts. **Every fix below is already reflected in the four package files** — no coder needs to re-derive them.

| # | Defect in the proposal | Why it is wrong | Fix in Pathayam |
|---|---|---|---|
| 1 | Both Rider Service (`ride_requests`) and Trip Service (`trips`) hold a `REQUESTED` state | Two services own the same fact. They will diverge the first time a message is lost, and nobody can say which is authoritative. | **Split by lifecycle phase.** `RideRequest` (Rider Service) owns pre-match: `PENDING → MATCHED / NO_DRIVER_FOUND / CANCELLED`. `Trip` (Trip Service) is created *on* `ride.matched` and starts at `MATCHED`. `Trip` never has a `REQUESTED` state. |
| 2 | "Matching Service checks driver availability from Driver Service" synchronously | Puts Driver Service in the critical path of every match: its latency becomes matching latency, its downtime becomes matching downtime, and it hard-couples two teams at build time. | **CQRS.** Matching maintains its own `driver_projection` table fed by `driver.availability.changed` and `driver.location.updated`. No synchronous call. Also removes the B↔C build dependency. |
| 3 | Trip flow `REQUESTED → MATCHED → ONGOING → COMPLETED` | Missing `DRIVER_ARRIVED` (you cannot start a trip the driver has not reached) and missing the post-completion payment states. A single `CANCELLED` also loses *who* cancelled, which decides who pays the fee. | Full machine: `MATCHED → DRIVER_ARRIVED → ONGOING → COMPLETED → PAID`, plus `PAYMENT_FAILED`, `CANCELLED_BY_RIDER`, `CANCELLED_BY_DRIVER`, `CANCELLED_BY_SYSTEM`. Transitions are guarded — see package C. |
| 4 | Two ride requests can be matched to the same driver concurrently | Classic lost update. Two matcher threads read `AVAILABLE`, both assign, one rider gets a driver who is already gone. | **Conditional update + optimistic lock.** Assignment is `UPDATE driver_projection SET status='RESERVED', version=version+1 WHERE driver_id=? AND status='AVAILABLE' AND version=?`; a row count of 0 means lost the race, pick the next candidate. Plus a partial unique index so a driver cannot hold two active offers. |
| 5 | "Payment Service handles refund requests for cancelled trips" | In the proposed flow payment only happens *after* completion, so a cancelled trip has nothing to refund. The requirement is unimplementable as written. | Cancellation charges a **cancellation fee** (₹30, only after `DRIVER_ARRIVED`); refunds exist only for the real cases — double charge, or a trip that was charged then voided. Documented in package C. |
| 6 | Rider must "view estimated fare before confirming", but fare lives in Payment Service and is only requested by Trip Service *at start* | The estimate is needed before a request exists, at a point where no trip and no payment record exist. The proposal has no path to produce it. | The **fare formula and its constants are frozen in the contract**. Rider Service computes a local, advisory *estimate* from those constants. Payment Service computes the *binding* fare at completion from the same constants. The duplication is deliberate and documented: an estimate is not a charge. It also removes a B→C dependency. |
| 7 | Rider and driver ratings are listed as features but no service owns them | An unassigned requirement is an unbuilt requirement. | `Trip Service` owns `trip_ratings` (one per trip per direction, immutable). It publishes `trip.rated`; Rider and Driver services keep denormalised aggregates. |
| 8 | Gateway "applies basic authentication checks" and forwards to services | If only the gateway checks, then any pod that can reach a service internally can impersonate anyone by setting a header. Worse, if the gateway forwards a client-supplied `X-User-Id` it never strips, the client picks its own identity. **This is an authentication bypass.** | Defence in depth: the gateway **strips** all inbound `X-User-*` and `X-Correlation-Id` headers before setting its own, *and* every downstream service independently validates the JWT via JWKS. |
| 9 | Eureka + Docker: services register with container-internal hostnames | The default registration uses the container hostname, which the host cannot resolve — a very common "it works in my IDE, breaks in Compose" failure. | Every service sets `eureka.instance.prefer-ip-address=true` and an explicit `eureka.instance.hostname`. Documented in every package file. |
| 10 | No consumer-queue discipline stated | Two services sharing a queue silently split message delivery between them, so each sees only some of the events. Non-deterministic, and brutal to debug. | Each service declares its **own** durable queue, named `pathayam.<service>.<event>`, bound to the `pathayam.events` exchange. No queue is shared. |
| 11 | Exchange/queue auto-creation assumed | Auto-created queues lack dead-letter configuration; a typo in a binding key silently creates an unbound queue. | Exchanges and queues are declared via Spring `@Configuration` AMQP `@Bean` declarations in each service, with `x-dead-letter-exchange` set on every queue. Verify on startup with `RabbitAdmin.declareExchange` / `declareQueue`. |
| 12 | "Separate database per service" with no isolation mechanism | Sharing one Postgres user across "separate" databases means any service can read any other's tables — the coupling the rule exists to prevent. | 8 logical databases, **8 distinct DB users**, each granted only its own database. Cross-database queries are impossible by permission, not by convention. |
| 13 | WebSocket traffic routed through Spring Cloud Gateway with no special config | Gateway needs an explicit `ws://` route; without it, the upgrade handshake 404s. And a scaled-out gateway without sticky sessions drops the connection on rebalance. | Explicit WebSocket route in package A, single gateway instance for the demo, documented as a known scaling limit. |
| 14 | Driver-offer timeout has no owner | If Matching offers a ride and the driver never answers, nothing times it out. A service restart loses in-memory timers, so pending offers hang forever. | Offer expiry is a **database column** (`expires_at`), swept by a scheduled poller. Restart-safe by construction. |
| 15 | *(new, RAG-specific)* Naïve RAG leaks data across users | If retrieval is not filtered by user, any user can ask "what were the last trips?" and receive somebody else's. | Every retrieval query is filtered `WHERE user_id = :caller OR user_id IS NULL`, and tool handlers **ignore** any `user_id` the model supplies, using the authenticated subject instead. Non-negotiable; tested. |
| 16 | *(new, RAG-specific)* `IVFFlat` index created on an empty table | `IVFFlat` builds its cluster centroids at index-creation time; built on an empty or tiny table it gives near-random recall forever. Extremely common production bug. | Use an **HNSW** index, which has no training step, and create it after the first ingest anyway. |
| 17 | *(new, RAG-specific)* Embedding dimension mismatch | `vector(N)` is fixed at DDL time; swapping the embedding model without a migration produces an insert error at best and silent garbage at worst. | Dimension **384** is frozen in the contract and asserted at service startup against the loaded model. Startup fails loudly on mismatch. |

## 7. Pinned versions

Do not deviate. These combinations are known-compatible; mixing them is the most common source of "it doesn't build."

```
Java                  21 (LTS)
Spring Boot           3.3.4
Spring Cloud          2023.0.3
PostgreSQL            16
pgvector              0.7.x
RabbitMQ              3.13
Redis                 7
Python                3.11
FastAPI               0.115.x
Node.js               20 LTS
Next.js               14.2.x
```

## 8. Claude API contract (package D only)

These are hard requirements. Getting them wrong produces HTTP 400s that are easy to misdiagnose.

- Python SDK: `pip install anthropic`. Client: `anthropic.Anthropic()` (reads `ANTHROPIC_API_KEY` from the environment; never hardcode it).
- Model id: **`claude-opus-5`** exactly. No date suffix.
- **Do not pass `temperature`, `top_p`, or `top_k`.** They are removed on this model and return HTTP 400.
- **Do not pass `thinking={"type": "enabled", "budget_tokens": N}`.** Removed; returns 400. Use `thinking={"type": "adaptive"}`.
- Thinking is **on by default** on `claude-opus-5`; `max_tokens` caps thinking *plus* answer text, so size it with headroom (16000 non-streaming, 64000 streaming).
- Control depth with `output_config={"effort": "medium"}` (`low`/`medium`/`high`/`xhigh`/`max`).
- Stream with `client.messages.stream(...)` and iterate `stream.text_stream`.
- Check `response.stop_reason == "refusal"` **before** reading `response.content` — on a refusal `content` is empty and indexing `content[0]` raises.
- Cache the large system prompt with `cache_control: {"type": "ephemeral"}` on the last system block. The cacheable minimum on this model is 512 tokens.
- Embeddings do **not** come from the Claude API. Package D uses a local `sentence-transformers` model (`all-MiniLM-L6-v2`, 384 dimensions) so the project runs offline and free.

## 9. Timeline (6 weeks)

| Week | A (Asig) | B (Utsho) | C (Taj) | D (Khan) |
|---|---|---|---|---|
| 1 | Eureka + Gateway skeleton, routes, Actuator | Rider/Driver skeletons, Flyway schemas | Matching/Trip/Payment skeletons, Flyway schemas | RAG service skeleton, corpus written, pgvector up |
| 2 | Identity: register/login, BCrypt, RS256 + JWKS | Rider CRUD, ride request create/cancel, outbox | Trip state machine + guards, unit tests | Chunker + embedder + ingest pipeline, `pytest` |
| 3 | Refresh rotation, lockout, gateway JWT filter + header stripping | Driver profile/vehicle/availability, optimistic lock | Matching read model + scoring + offer/timeout | Hybrid retrieval + RRF, `/chat` non-streaming |
| 4 | Rate limiting, circuit breakers, Notification consumer + DLT | WebSocket location stream, trip-history read model | Payment: fare engine, mock PSP, idempotency, refunds | Streaming SSE, tool-calling, injection guards |
| 5 | Testcontainers tests, Dockerfiles, hardening | Testcontainers tests, Dockerfile | Saga wiring + compensation, Testcontainers tests | Frontend: auth, rider flow, driver flow, chat widget |
| 6 | Buffer / bug-fix | Buffer / bug-fix | Buffer / bug-fix | **Integration**: compose all, seed, end-to-end demo, report, slides |

Weeks 1–5 are strictly parallel. Nobody blocks anybody. Week 6 integration is Khan's, as requested.

## 10. Repository layout (target, after integration)

```
pathayam/
├─ docker-compose.yml
├─ CONTRACTS.md
├─ infra/
│  ├─ postgres/init.sql            # 8 databases + 8 users
│  └─ rabbitmq/setup-exchanges-queues.sh
├─ services/
│  ├─ service-registry/            # A
│  ├─ api-gateway/                 # A
│  ├─ identity-service/            # A
│  ├─ notification-service/        # A
│  ├─ rider-service/               # B
│  ├─ driver-service/              # B
│  ├─ matching-service/            # C
│  ├─ trip-service/                # C
│  ├─ payment-service/             # C
│  └─ rag-service/                 # D (Python)
├─ frontend/                       # D (Next.js)
└─ docs/
```

Until integration week, each person works in their **own repository or their own branch**, containing only their own directories. Nobody edits anyone else's tree.

## 11. Git rules — read before your first commit

**These commits must look like human work by the four named authors. There must be no trace of an AI assistant anywhere in the repository history.**

1. **Set your identity in every clone:**
   ```bash
   git config user.name "Your Full Name"
   ```
   ```bash
   git config user.email "your.student.email@iut-dhaka.edu"
   ```
2. **Never include a `Co-Authored-By:` trailer.** Not for Claude, not for any assistant, not for anyone who did not write the code.
3. **Never include** "Generated with", "Co-authored-by: Claude", "🤖", or any assistant name/URL in a commit message, PR body, code comment, README, or file header.
4. **Do not commit** `.claude/`, `.cursor/`, `.aider*`, `CLAUDE.md`, chat transcripts, or these planning files' AI-facing sections. Add them to `.gitignore`.
5. **Commit format** — Conventional Commits, imperative mood, no trailers:
   ```
   feat(identity): add refresh token rotation with reuse detection
   fix(matching): prevent double assignment via conditional update
   test(trip): cover cancellation after driver arrival
   docs(payment): document fare rounding rules
   ```
6. **Branch naming:** `<initials>/<service>/<short-topic>` — e.g. `ara/identity/jwks-rotation`, `mbt/trip/state-machine`.
7. **Commit in meaningful increments**, not one giant "add everything" commit. A commit should compile and its tests should pass.
8. **Before pushing:** `git log --format='%an <%ae>%n%b' | grep -iE 'claude|anthropic|co-authored|generated with'` must print nothing.

## 12. Definition of done (applies to every package)

A package is done when all of the following are true:

- [ ] `mvn clean verify` (or `pytest` / `npm run build && npm test`) passes from a clean checkout.
- [ ] Flyway migrations create the schema from empty; running them twice is a no-op.
- [ ] Every endpoint in the package's contract returns the documented status codes, including the error cases.
- [ ] Every listed edge case has a test that fails if the guard is removed.
- [ ] Every RabbitMQ producer has a test asserting the exact envelope published to the `pathayam.events` exchange; every consumer has a test driven by a canned envelope delivered to its queue.
- [ ] Consumers are idempotent: replaying the same event twice changes nothing the second time, and there is a test proving it.
- [ ] The service starts with `pathayam.security.mode=dev` and no other Pathayam service running.
- [ ] `Dockerfile` builds; `/actuator/health` (or `/health`) returns 200.
- [ ] Test coverage ≥ 70% on service/domain classes (`jacoco` for Java, `pytest-cov` for Python).
- [ ] `git log` contains no AI attribution (§11.8).
