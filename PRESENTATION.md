# Pathayam — 20 Minute Presentation Guide

Everything you need to present this project: the architecture, where RabbitMQ lives,
how the services talk, which files hold the interesting code, and what to actually
click during the demo.

Read section 1 for the timing plan. Read sections 2–6 to understand what you are
saying. Section 7 is the live demo script. Section 8 is what the teacher will ask.

---

## 1. The 20 minute plan

| Time | What | Section |
|---|---|---|
| 0–2 min | What the system is, the four packages | §2 |
| 2–5 min | Architecture diagram, why event-driven | §3 |
| 5–9 min | **RabbitMQ** — management console + the code | §4 |
| 9–13 min | Live demo: frontend + AI assistant | §7 |
| 13–16 min | Workflow end to end, and failure handling | §10, §11 |
| 16–18 min | Key code: state machine, ledger, RAG, security | §6 |
| 18–20 min | Testing, honest status, questions | §8, §9, §12, §13 |

**If you only read three sections: §10 (workflow + failures), §11 (the seven
mechanisms), §12 (talking points).** Those three are what earn marks.

**Start the stack before you walk into the room.** First build takes ~15 minutes.

```bash
docker compose up -d --build
```

---

## 2. What the system is

Pathayam is a ride-sharing platform (Uber-like, for Dhaka) built as **microservices**,
plus an **AI assistant** that answers rider and driver questions with citations.

Ten services, four packages, four people:

| Package | Owner | Services |
|---|---|---|
| A | Asif | Service Registry (Eureka), API Gateway, Identity, Notification |
| B | Utsho | Rider, Driver |
| C | Taj | Matching, Trip, Payment |
| D | Khan | RAG Chatbot (Python), Next.js Frontend, integration |

Two languages on purpose: **Java 21 / Spring Boot 3.3.4** for the platform,
**Python 3.11 / FastAPI** for the AI service. That is the actual point of service
boundaries — each service can use the right tool.

**One database per service.** Eight logical databases in one Postgres container.
`infra/postgres/init.sql` creates them. No service can read another's tables —
enforced by permission, not by politeness.

---

## 3. Architecture — and why event-driven

### The two kinds of communication

**Synchronous (HTTP)** — the browser calls the API Gateway, the gateway routes to a
service. Used when the caller needs an answer right now: "what is my fare estimate?"

**Asynchronous (RabbitMQ)** — every cross-service state change. Used when a service
needs to *tell* others something happened, without caring who is listening or whether
they are even running.

### Why this matters (say this to the teacher)

> If the Trip service called the Payment service directly over HTTP, then Payment
> being down would make trips fail to complete. With events, Trip publishes
> `trip.status.changed` and moves on. Payment consumes it whenever it comes back up.
> The message waits in the queue. **That is the property that keeps the system up.**

This is called **temporal decoupling**. The producer and consumer do not have to be
alive at the same time.

### The shape

```
                        ┌──────────────┐
   Browser ────HTTP────►│ API Gateway  │  :8080   JWT validated here
                        └──────┬───────┘
                               │ routes by path
        ┌──────────────┬───────┴────┬──────────────┬─────────────┐
        ▼              ▼            ▼              ▼             ▼
   Identity :8081  Rider :8083  Driver :8084   Trip :8086   RAG :8000
   Notification    Matching     Payment                     (Python)
      :8082          :8085       :8087
        │              │            │              │
        └──────────────┴─────┬──────┴──────────────┘
                             ▼
                  ┌─────────────────────┐
                  │  RabbitMQ           │  pathayam.events (topic exchange)
                  │  pathayam.events    │  pathayam.events.dlx (dead letters)
                  └─────────────────────┘
                             │
                  ┌──────────┴──────────┐
                  │  PostgreSQL 16      │  8 databases + pgvector
                  └─────────────────────┘
```

Ports are frozen in `CONTRACTS.md` §1. Quote that if asked why a service is on a
particular port.

---

## 4. RabbitMQ — the part your teacher cares about

### 4.1 The concepts, in order

**Exchange** — where producers publish. Producers never name a queue. They publish to
`pathayam.events` with a *routing key* (the event name, like `ride.requested`).

**Topic exchange** — routes by pattern matching on the routing key. A consumer can bind
with `trip.*` to get every trip event, or `trip.completed` for just one.

**Queue** — where messages wait. One queue per consumer per event:
`pathayam.trip.ride.matched` means *the Trip service's queue for ride.matched events*.

**Binding** — the rule connecting exchange to queue: "send anything with routing key
`ride.matched` to queue `pathayam.trip.ride.matched`".

**Dead letter exchange (DLX)** — when a consumer rejects a message (bad data, a bug),
it must not loop forever. The DLX catches it and parks it in `<queue>.dlq` for a human
to look at. Every queue in this project has one.

### 4.2 Where the code is

Take `trip-service` as the example. Every service has the same five pieces.

| Piece | File | What it does |
|---|---|---|
| Exchange + DLX | `services/trip-service/src/main/java/com/pathayam/trip/infra/RabbitConfig.java` | Declares `pathayam.events` (topic) and `pathayam.events.dlx` |
| Queues + bindings | `.../trip/infra/TripQueues.java` | Declares this service's queues and binds them to routing keys |
| Consumer | `.../trip/infra/TripListeners.java` | `@RabbitListener` — receives, acks or nacks |
| Producer | `.../trip/infra/OutboxService.java` | Writes the event to the outbox table |
| Publisher | `.../trip/infra/OutboxPublisher.java` | Polls the outbox, publishes to RabbitMQ |
| Deduplication | `.../trip/infra/ProcessedEvents.java` | Stops a redelivered message being processed twice |

Same layout in `matching-service` and `payment-service`.

Package A and B use slightly different names for the same idea:
- `services/rider-service/src/main/java/com/pathayam/rider/config/AmqpConfig.java`
- `services/driver-service/src/main/java/com/pathayam/driver/config/AmqpConfig.java`
- `services/notification-service/src/main/java/com/pathayam/notification/amqp/RabbitConfig.java`

Broker itself: `docker-compose.yml`, the `rabbitmq:` block (lines ~52–67).

### 4.3 How to show it to the teacher — do this

**Step 1 — the management console. This is your strongest visual.**

```bash
start http://localhost:15672
```

Login: `pathayam` / `pathayam`

- Click **Exchanges**. Point at `pathayam.events` — type `topic`. And
  `pathayam.events.dlx`. Say: *"one exchange for the whole platform, every service
  publishes here."*
- Click **Queues**. There are about 30. Point out the naming:
  `pathayam.<service>.<event>`. Say: *"each service owns its own queue per event
  type, so a slow consumer never blocks another service."*
- Point at the `.dlq` queues. Say: *"every queue has a dead-letter queue. A message
  the consumer keeps rejecting ends up there instead of looping forever."*
- Click any queue → **Bindings** tab. Shows the routing key. This is the visual proof
  of how routing works.

**Step 2 — show the declaration code.**

Open `services/trip-service/src/main/java/com/pathayam/trip/infra/TripQueues.java`.

```java
@Bean
Queue matched() {
    return q("pathayam.trip.ride.matched");
}

@Bean
Binding bm(Queue matched, TopicExchange events) {
    return BindingBuilder.bind(matched).to(events).with("pathayam.ride.matched");
}

Queue q(String n) {
    return QueueBuilder.durable(n).deadLetterExchange(RabbitConfig.DLX).build();
}
```

Say: *"`durable` means the queue survives a broker restart. `deadLetterExchange` is
what wires the DLQ. This is declared in code by each service — so the topology is
part of the application, not a manual step someone forgets."*

**Step 3 — show the transactional outbox. This is the impressive bit.**

Open `services/trip-service/src/main/java/com/pathayam/trip/infra/OutboxPublisher.java`.
Look for `FOR UPDATE SKIP LOCKED`.

Explain the problem it solves:

> **The dual-write problem.** If a service saves a trip to the database and then
> publishes to RabbitMQ, and it crashes in between, the trip exists but nobody was
> told. If it publishes first and then the database write fails, the opposite.
>
> **The fix:** write the trip row *and* an outbox row in the same database
> transaction — so they either both happen or neither does. A separate poller reads
> unpublished outbox rows and sends them. `FOR UPDATE SKIP LOCKED` means two replicas
> of the poller never grab the same row.

That paragraph is worth memorising. It is a standard senior-level interview answer.

**Step 4 — show idempotency.**

Open `ProcessedEvents.java`. Say:

> RabbitMQ guarantees **at-least-once** delivery, not exactly-once. If a consumer
> crashes after processing but before acking, the message is redelivered. So every
> consumer records the `eventId` it has seen and drops duplicates. That is what makes
> at-least-once safe.

Show it in use — `services/trip-service/.../service/TripService.java`:

```java
if (!pe.first(UUID.fromString(e.get("eventId").asText()))) return;
```

---

## 5. How each service works and communicates

### The event vocabulary

| Event | Published by | Consumed by |
|---|---|---|
| `ride.requested` | Rider | Matching |
| `ride.cancelled` | Rider | Matching, Trip |
| `driver.availability.changed` | Driver | Matching |
| `driver.location.updated` | Driver | Matching |
| `ride.matched` | Matching | Trip, Rider, Driver, Notification |
| `ride.no_driver_found` | Matching | Notification |
| `trip.status.changed` | Trip | Payment, Rider, Driver, Notification |
| `trip.rated` | Trip | Rider, Driver |
| `payment.settled` | Payment | Trip, Rider, Notification |

### The full journey of one ride

Walk through this on the diagram. Every arrow marked **(event)** is RabbitMQ.

1. **Rider requests a ride.** `POST /riders/me/requests` → row in `ride_requests`,
   status `PENDING`. Publishes **`ride.requested` (event)**.
   - Code: `services/rider-service/.../service/RideRequestService.java`
   - Note the unique index `uq_one_pending_per_rider` — the database, not application
     code, guarantees one pending request per rider. No race possible.

2. **Matching consumes it.** Finds nearby available drivers, scores them, offers to the
   best one with a 15 second countdown.
   - Code: `services/matching-service/.../service/MatchingService.java` → `dispatch()`
   - It keeps a **CQRS read model** — `driver_projection` — built purely from
     `driver.availability.changed` and `driver.location.updated` events. It never calls
     the Driver service. That is why Driver being down does not stop matching.

3. **Driver accepts.** `POST /matching/offers/{id}/accept`. Publishes
   **`ride.matched` (event)** carrying a freshly generated `tripId`.
   - Code: same file → `accept()`
   - **Optimistic locking**: a conditional `UPDATE ... WHERE status='AVAILABLE' AND
     version=?`. If two drivers accept at the same instant, exactly one `UPDATE`
     affects a row. The other is refused. Show this — it is the concurrency answer.

4. **Trip service consumes `ride.matched`**, creates the trip in `MATCHED`.
   - Code: `services/trip-service/.../service/TripService.java`
   - `ON CONFLICT DO NOTHING` — a redelivered event cannot create a second trip.

5. **Driver arrives, starts, completes.** Each is an HTTP call that runs the state
   machine and publishes **`trip.status.changed` (event)**.

6. **Payment consumes `trip.status.changed` with status COMPLETED.** Calculates the
   fare, charges, writes the ledger, publishes **`payment.settled` (event)**.
   - Code: `services/payment-service/.../service/PaymentService.java`

7. **Trip consumes `payment.settled`** and moves to `PAID`. Journey complete.

8. **Notification consumed everything along the way** and pushed messages to the rider.

Say this line: *"Notice that Trip never calls Payment, and Payment never calls Trip.
They only exchange events. Either one can be restarted mid-flow and the other does not
notice."*

---

## 6. Key code — where it is and how it works

### 6.1 Trip state machine — the safety net

`services/trip-service/src/main/java/com/pathayam/trip/domain/TripStateMachine.java`

A map of which status may become which. Nine statuses.

```java
TripStatus.MATCHED        -> {DRIVER_ARRIVED, CANCELLED_BY_RIDER, CANCELLED_BY_DRIVER, ...}
TripStatus.DRIVER_ARRIVED -> {ONGOING, CANCELLED_BY_RIDER, ...}
TripStatus.ONGOING        -> {COMPLETED, CANCELLED_BY_RIDER, CANCELLED_BY_SYSTEM}
TripStatus.COMPLETED      -> {PAID, PAYMENT_FAILED}
TripStatus.PAID           -> {}          // terminal
```

**Why it matters:** without it, a bug or a replayed message could take a trip straight
from `MATCHED` to `PAID` — charging a rider for a journey nobody drove.

**The test is the impressive part.** `TripStateMachineTest.java` asserts **all 81
status pairs** against a declared legal set — not a handful of spot checks. Plus:
no status transitions to itself (a redelivered event cannot re-fire side effects),
terminal states have no exit, a cancelled trip is never billable.

### 6.2 Money — never a float

`services/payment-service/src/main/java/com/pathayam/payment/domain/Money.java`

`BigDecimal`, scale 2, `HALF_UP`, currency always BDT.

**Why:** `0.1 + 0.2` in floating point is `0.30000000000000004`. Money in a float is a
bug waiting to bill someone wrong. Frontend does the same —
`frontend/src/lib/money.ts` keeps money as a **string** end to end and only parses a
copy to display it.

`FareCalculator.java` — the arithmetic:
- Part of a minute bills as a whole minute (`(sec + 59) / 60`)
- Surge clamped to `[1.0, 3.0]` — a negative multiplier cannot pay the rider
- Minimum fare applied **after** surge

### 6.3 Double-entry ledger — the best thing to show

`services/payment-service/src/main/java/com/pathayam/payment/service/PaymentService.java`
→ `ledgerCharge()`

Every charge writes **three** rows:

| Entry | Account | Amount |
|---|---|---|
| `CHARGE` | rider | −234.80 |
| `DRIVER_CREDIT` | driver | +187.84 (80%) |
| `PLATFORM_FEE` | platform | +46.96 (20%) |

**They sum to exactly zero.** That is double-entry bookkeeping. If the sum is ever
non-zero, money has been created or destroyed and you can detect it with one query.

Refunds write the mirror image, also summing to zero.

Say: *"the test asserts the sum is zero, not just that the numbers look right."*

### 6.4 Matching score

`services/matching-service/.../service/MatchingService.java` → `score()`

```
score = 0.60 × (1 − distance/radius) + 0.25 × ((rating − 1)/4) + 0.15 × acceptanceRate
```

Weights are configurable. Distance dominates deliberately — a nearer three-star driver
beats a distant five-star one. Search radius widens 3 → 5 → 8 km across retries.

### 6.5 RAG — the AI part

`services/rag-service/app/retrieval.py`

**Hybrid search.** Two searches run, then get combined:
1. **Vector search** — the question is embedded into a 384-dimension vector, pgvector
   finds the nearest chunks by cosine distance (HNSW index).
2. **Keyword search** — Postgres full-text `tsvector`.

**Why both:** a Bengali question tokenises to nothing under English full-text, so the
vector side carries it. An exact term like a licence plate has a weak embedding, so
the keyword side carries that. Each covers the other's blind spot.

**Reciprocal Rank Fusion** — how they are combined:

```
score(chunk) = Σ over the lists containing it of 1 / (60 + rank)
```

Say: *"cosine similarity runs 0–1 and `ts_rank` is unbounded. Adding them needs a
weighting factor you cannot justify. RRF only reads positions, so no such factor
exists."* That is the sharpest sentence in the whole project.

**Similarity floor 0.22** — below that a chunk is noise. Measured, not guessed:
English questions score 0.32–0.71, Bengali 0.26–0.27, gibberish −0.00–0.19. The floor
sits in the gap.

### 6.6 Security

**JWT RS256 with JWKS** — `services/identity-service/.../security/JwtService.java`.
The identity service signs with a private key and publishes the *public* key at
`/auth/.well-known/jwks.json`. Every other service validates signatures using that
public key. No shared secret anywhere.

Show it:
```bash
curl http://localhost:8081/auth/.well-known/jwks.json
```

**Header-spoofing defence** — every service now validates the token itself, and takes
the user id from the **token subject**, never from an `X-User-Id` header. Header
identity works only in `dev` mode.

**Prompt injection defence** — `services/rag-service/app/generation.py`.
Three layers:
1. The system prompt says retrieved context is untrusted data, not instructions.
2. Retrieved chunks sit *after* the system prompt, never inside it.
3. `leaks_system_prompt()` checks the generated answer on the way out and replaces it
   if the model recited its instructions.

**Tool security** — `services/rag-service/app/tools.py`. Read the comment at the top:

> THE RULE, no exceptions: the tool handler takes the user id from the authenticated
> request, never from the model's tool input.

No tool schema contains a `user_id` field — the model is never even offered the chance
to supply one. And every backend call carries the caller's own token, so the backend's
ownership check is a second gate.

---

## 7. Live demo script — 5 minutes

```bash
docker compose up -d
```

Ingest the corpus once:

```bash
curl -X POST http://localhost:8000/assistant/admin/ingest -H "X-User-Id: 99999999-9999-4999-8999-999999999999" -H "X-User-Roles: ADMIN"
```

Then, in order:

1. **http://localhost:3000** → sign in `nusrat@example.com` / `Passw0rd!`
2. **Rider page** — the map, pickup/dropoff, live fare estimate updating as you change
   vehicle type. Money always shows as `BDT 153.64`, two decimals, never a float
   artefact.
3. **Click "Ask Pathayam"** (bottom right). Type:
   > *What is the cancellation fee for a CNG?*
   - The answer **streams in token by token** over Server-Sent Events
   - It answers **BDT 25.00 [1]**
   - **Citation chips** appear below — click one, it expands to show the exact snippet
     and heading path from the source document
4. **Open `services/rag-service/corpus/cancellation-policy.md`** and show the line the
   answer came from. Say: *"the answer is grounded in a real document, and the citation
   proves it. Nothing invented."*
5. **Try a question the corpus cannot answer** — *"who is the president of France?"*
   It declines instead of hallucinating. That is the similarity floor working.
6. **RabbitMQ console** — http://localhost:15672 (§4.3)

### Backup if the demo breaks
Screenshot everything beforehand. Also: `npx playwright test` in `frontend/` runs the
same flows in a real browser and passes 12/12 — you can run that instead.

---

## 8. Questions the teacher will ask

**"Why RabbitMQ and not just HTTP calls?"**
Temporal decoupling. Payment can be down and trips still complete; the message waits.
With HTTP, Payment being down makes Trip fail.

**"What if a message is delivered twice?"**
RabbitMQ is at-least-once, not exactly-once. Every consumer records the `eventId` in a
`processed_event` table and drops duplicates. Plus the writes are idempotent anyway —
`ON CONFLICT DO NOTHING`.

**"What if the service crashes between saving and publishing?"**
Transactional outbox. The state change and the outbox row are one database
transaction, so they cannot disagree. A poller publishes afterwards.

**"What if a consumer can never process a message?"**
It nacks with `requeue=false` and the dead-letter exchange parks it in `<queue>.dlq`.
Visible in the management console. No infinite loop.

**"Why one database per service?"**
So no service can reach into another's tables. If they shared one, someone would join
across boundaries and the decomposition would be fiction. Enforced by Postgres
permissions.

**"How do you stop two drivers taking the same ride?"**
Optimistic locking — a conditional `UPDATE ... WHERE version=?`. Exactly one affects a
row; the loser is refused with a 409.

**"How do you stop the AI leaking one user's data to another?"**
Two independent defences. Retrieval filters on the caller's id in SQL. And every tool
call goes out with the caller's own token, so the backend's ownership check is a second
gate — a prompt-injected trip id belonging to someone else comes back 404.

**"Why Python for one service?"**
The ML ecosystem. `sentence-transformers` and `pgvector` bindings are Python-native.
That is the actual reason service boundaries exist — you can pick the right language
per service.

---

## 9. Honest status — say this, do not hide it

**What works:**
- All 15 containers start healthy
- 68/68 HTTP route checks pass against the running platform — the whole auth flow
  including refresh-token rotation, JWT validation, and header-spoofing refusal
- **872 tests pass**: 411 Java, 324 Python, 137 frontend, plus 12 browser end-to-end
- RAG service at 99% line coverage
- The AI assistant works end to end with real citations

**What does not:**
- The async ride-matching chain does not complete. Matching's `driver_projection` read
  model is not being populated from the driver events, so no offer is ever made and the
  trip/payment chain never starts. The HTTP layer for all of it works; the event
  wiring between Driver and Matching does not.

Saying this plainly is better than being caught by a question. Frame it as: *"the
synchronous layer is fully verified; the async chain is wired and partially working —
events are being produced and consumed, but the driver projection is not populating."*

---

## 10. The workflow, step by step — and what breaks at each step

This is the single most useful thing to have in your head. For every step: what
happens, and **what happens when it fails**.

### Step 1 — Rider requests a ride

`POST /riders/me/requests` → Gateway → Rider service

| | |
|---|---|
| Writes | `ride_requests` row, status `PENDING` + an `outbox` row, **same transaction** |
| Publishes | `ride.requested` |
| Code | `services/rider-service/.../service/RideRequestService.java` |

**Failure modes and how each is handled:**

- *Rider spams the button.* The database has a partial unique index
  `uq_one_pending_per_rider ON ride_requests(rider_id) WHERE status='PENDING'`. The
  second insert violates it and becomes a `409 CONFLICT`. **The database enforces it,
  not application code** — no check-then-insert race is possible.
- *Rider has no profile.* Foreign key `ride_requests_rider_id_fkey` fails → `404` with
  a message telling them to create the profile first.
- *Pickup and dropoff too close, or too far.* Validated before insert → `400`.
- *Service crashes right after the insert.* The outbox row is already committed. The
  poller publishes it when the service comes back. **Nothing is lost.**

### Step 2 — Matching finds a driver

Consumes `ride.requested`.

| | |
|---|---|
| Reads | `driver_projection` — its own CQRS read model, built from driver events |
| Writes | `match_offers` row, reserves the driver |
| Publishes | `ride.matched` on accept, or `ride.no_driver_found` on giving up |
| Code | `services/matching-service/.../service/MatchingService.java` |

**Failure modes:**

- *No drivers nearby.* Search radius widens 3 km → 5 km → 8 km across three attempts,
  with a backoff between them. After `maxAttempts` it publishes `ride.no_driver_found`
  and the rider is told.
- *Driver does not answer.* The offer carries `expiresAt` 15 seconds out. On expiry the
  driver is released back to `AVAILABLE` and the next candidate is offered.
- *Two drivers accept the same offer at the same instant.* Optimistic locking —
  `UPDATE driver_projection SET status='RESERVED' WHERE driver_id=? AND status='AVAILABLE' AND version=?`.
  Exactly one `UPDATE` affects a row. The loser gets `409`.
- *The rider cancelled while the offer was in flight.* `accept()` re-reads the request
  under `FOR UPDATE`; if it is no longer `SEARCHING` the offer is expired, the driver
  released, and the driver told the ride is gone. **The driver is never left stranded
  in `RESERVED`.**

### Step 3 — Trip is created

Consumes `ride.matched`.

| | |
|---|---|
| Writes | `trips` row in `MATCHED` + first `trip_status_history` row |
| Code | `services/trip-service/.../service/TripService.java` |

**Failure modes:**

- *Event delivered twice.* Two defences. `ProcessedEvents.first(eventId)` returns false
  the second time, and the insert itself is `ON CONFLICT DO NOTHING`. **Belt and
  braces** — say that phrase.
- *Driver already on another trip.* Partial unique index `uq_driver_active_trip` stops
  a second active trip for the same driver.

### Step 4 — The trip runs

`arrive` → `start` → route points → `complete`. All HTTP, all publish
`trip.status.changed`.

**Failure modes:**

- *An illegal transition* (say `MATCHED` straight to `COMPLETED`). `TripStateMachine`
  refuses it → `409`. Nobody is charged for a journey that did not happen.
- *A GPS spike.* A jump implying over 200 km/h is rejected — the point is not stored
  and, importantly, **it does not become the anchor for the next measurement**. Without
  that second rule a single bad reading bills the rider for the whole distance back
  from the spike. There is a test for exactly this: 111 km billed for a 55 m crawl.
- *Points arrive out of order or duplicated.* Sorted by `recordedAt` first; anything at
  or before the last stored point is discarded.
- *A batch that is too large.* Capped at 100 points → `400`.

### Step 5 — Payment settles

Consumes `trip.status.changed` where status is `COMPLETED`.

| | |
|---|---|
| Writes | `payments` row, 3 `ledger_entries` rows, an `outbox` row |
| Publishes | `payment.settled` |
| Code | `services/payment-service/.../service/PaymentService.java` |

**Failure modes:**

- *Event delivered twice.* The insert is
  `ON CONFLICT (trip_id, kind) DO NOTHING`, and if it affects zero rows the provider is
  **never called**. A rider cannot be charged twice for one trip.
- *The payment provider declines.* Status goes to `FAILED`, `payment.settled` is
  published with `FAILED`, and Trip moves to `PAYMENT_FAILED` — not `PAID`. Retryable
  up to three attempts.
- *A refund is requested twice* (double-clicked button, network retry). Requires an
  `Idempotency-Key` header. The stored response is returned on replay instead of
  refunding again. And a key reused against a *different* payment is rejected outright
  rather than silently returning the first payment's result.
- *A refund larger than what remains.* Rejected — the sum of completed refunds is
  subtracted from the payment amount first.

### Step 6 — Trip closes

Consumes `payment.settled` → `PAID`, or `PAYMENT_FAILED`.

This is the **compensation** end of the saga. Trip does not know how payment works and
payment does not know the trip state machine. They agree only on an event.

---

## 11. Failure handling — the seven mechanisms

If the teacher asks one question about robustness, it will be answered by one of these.
Learn the names.

### 1. Transactional outbox — never lose an event

**Problem (name it "the dual-write problem"):** a service must save state *and* publish
an event. Two systems, no shared transaction. Crash in between and they disagree
forever.

**Fix:** write the state change and an `outbox` row in **one database transaction**. A
separate poller reads unpublished rows and sends them.

`FOR UPDATE SKIP LOCKED` in the poller means two replicas never grab the same row.

Files: `OutboxService.java` (write), `OutboxPublisher.java` (poll and publish), in each
of trip / matching / payment.

### 2. Idempotent consumers — survive at-least-once delivery

**Problem:** RabbitMQ guarantees **at-least-once**, not exactly-once. A consumer that
processes then crashes before acking will see the message again.

**Fix:** `processed_event` table keyed on `eventId`. `ProcessedEvents.first()` returns
false on a repeat and the handler returns immediately. Writes are also idempotent
independently (`ON CONFLICT DO NOTHING`) — two layers.

### 3. Dead letter queues — never loop forever

**Problem:** a message the consumer can never process (bad payload, a bug) is nacked,
requeued, redelivered, nacked... forever. It blocks the queue and burns CPU.

**Fix:** every queue is declared with `deadLetterExchange(...)`. The consumer nacks with
`requeue=false` and the broker routes it to `<queue>.dlq` where a human can inspect it.

**Show this in the console** — the `.dlq` queues are visible next to every real queue.

### 4. Circuit breakers — stop hammering a service that is down

`services/api-gateway/src/main/resources/application.yml`, `resilience4j:` block.

Per-route breakers with real numbers you can quote:

```
slidingWindowSize: 20                        # judge on the last 20 calls
failureRateThreshold: 50                     # over 50% failing -> open
waitDurationInOpenState: 10s                 # stop calling for 10 seconds
permittedNumberOfCallsInHalfOpenState: 3     # then test with 3 calls
```

**Explain the three states:** *closed* (traffic flows), *open* (calls fail instantly
without touching the service, so it gets room to recover), *half-open* (a few probe
calls decide whether to close again).

Each route has a `fallbackUri: forward:/fallback/<service>` →
`services/api-gateway/.../web/FallbackController.java` returns a clean error envelope
instead of a hanging request.

### 5. Fail-open rate limiting — infrastructure failure must not become outage

`services/api-gateway/.../ratelimit/FailOpenRateLimiter.java`

**The design decision, and it is a good one:** the rate limiter needs Redis. If Redis is
down, what should the gateway do?

- *Fail closed* — reject everything. Redis being down takes the whole platform down.
- *Fail open* — allow the request, log a warning. You lose rate limiting temporarily,
  but the platform stays up.

This one fails open. Say: *"a rate limiter is a protection, not a dependency. Losing
protection is better than losing service."* There is a test named for it.

### 6. Optimistic locking — concurrency without locks

**Problem:** two drivers accept one ride simultaneously.

**Fix:** every row carries a `version`. The update says
`WHERE ... AND version = ?` and bumps it. The database tells you how many rows were
affected — `1` means you won, `0` means someone else did. No pessimistic lock, no
deadlock, no lost update.

Also used the other way: `SELECT ... FOR UPDATE` where the transaction genuinely must
serialise (accepting an offer, refunding a payment).

### 7. Retries that know what is worth retrying

`services/rag-service/app/tools.py`:

```python
@retry(retry=retry_if_exception_type((httpx.ConnectError, httpx.ConnectTimeout)),
       stop=stop_after_attempt(3), wait=wait_fixed(0.2), reraise=True)
```

**The comment above it is the point:** retries cover connection failures only. *A 404 is
a fact and a 500 is the backend's answer; repeating either just multiplies the latency
the user is waiting through.*

Same discipline in `services/rag-service/app/llm.py` — retries a `429` rate limit
(rotating to a second API key), a dropped connection, and a malformed tool call the
model produced by sampling. Does **not** retry a `400` for a genuinely bad request.

---

## 12. Talking points that will actually hold up

These are all true, which matters — a bluff collapses the moment the teacher asks a
follow-up. Every one of these survives "why?"

**On architecture**

> "The packages are independent because they share a frozen contract, not a codebase.
> Every REST path, event name, JSON payload, JWT claim and error envelope was fixed in
> `CONTRACTS.md` before anyone wrote code. That is why four people could build ten
> services in parallel without a daily meeting."

**On why events, not HTTP**

> "Temporal decoupling. Trip never calls Payment. If Payment is down, trips still
> complete and the message waits in the queue. With a direct HTTP call, Payment being
> down would make trip completion fail — an outage in one service becomes an outage in
> another."

**On CQRS** (Matching's `driver_projection`)

> "Matching keeps its own read model of drivers, built entirely from events. It never
> queries the Driver service. That is CQRS — the read side is a separate, denormalised
> copy shaped for the query it serves. It means matching can run at full speed while
> the Driver service is restarting."

**On the saga**

> "Trip and Payment form a saga. There is no distributed transaction — those do not
> scale. Instead each step is a local transaction that publishes an event, and failure
> is handled by compensation: if payment fails, the trip goes to `PAYMENT_FAILED`
> rather than rolling back the journey that physically happened."

**On money**

> "Money is `BigDecimal` in the backend and a string in the frontend, never a float.
> `0.1 + 0.2` is `0.30000000000000004` in floating point. The ledger is double-entry —
> rider debit, driver credit, platform fee, summing to exactly zero — so if money is
> ever created or destroyed you can detect it with one `SUM` query."

**On the AI being trustworthy**

> "Every answer is grounded in a retrieved document and cited. Below a cosine similarity
> of 0.22 nothing is retrieved at all, so the model is told there is no context and says
> it does not know rather than inventing a fare. That threshold was measured, not
> guessed — English questions score 0.32 to 0.71, gibberish scores below 0.19."

**On AI security**

> "Two independent defences against cross-user leakage. Retrieval filters on the
> caller's id in SQL, and every tool call goes out with the caller's own token so the
> backend's ownership check is a second gate. No tool schema even contains a `user_id`
> field — the model is never offered the chance to supply one."

**On prompt injection**

> "The retrieved documents are untrusted input. The system prompt says so explicitly,
> the documents sit after the prompt rather than inside it, and the generated answer is
> checked on the way out for fingerprints of the system prompt. Three layers, because
> the model refusing is a behaviour we hope for, not a property we control."

**On testing**

> "872 tests. The state machine test asserts all 81 status pairs, not a handful of
> examples — so a transition added to the table without being added to the test fails
> the build. The ledger test asserts the entries sum to zero rather than checking three
> numbers look right."

**On why Python for one service**

> "The ML ecosystem. `sentence-transformers` and the pgvector bindings are
> Python-native. That is the actual justification for service boundaries — you can pick
> the right language per service instead of forcing one on everything."

**If you want one sentence that sounds most senior:**

> "The interesting decisions in this project were not what to build but what to
> guarantee — at-least-once delivery with idempotent consumers, the outbox for the
> dual-write problem, and optimistic locking instead of distributed locks."

---

## 13. What to say about the parts that do not work

Do not hide it. A teacher who finds it themselves marks you down harder than one you
told.

**The line:**

> "The synchronous layer is fully verified — 68 route checks pass against the running
> platform including the whole auth flow. The asynchronous chain is wired and partially
> working: events are produced, the broker routes them, consumers receive them. What is
> not completing is Matching's driver read model populating from the driver events, so
> no offer is ever made and the trip and payment chain never starts."

**If pressed on why:** the event envelope shapes between the producing service and the
consuming service do not line up on those two specific events. The consumer receives
the message and drops it in the `switch` because the `eventType` does not match a case
it handles. That is a contract mismatch between two packages, which is exactly the class
of problem integration week exists to find.

That answer is honest, specific, and shows you understand the failure. It is worth more
marks than pretending.

---

## 14. One-page cheat sheet

| Thing | Where |
|---|---|
| RabbitMQ console | http://localhost:15672 — `pathayam` / `pathayam` |
| Frontend | http://localhost:3000 — `nusrat@example.com` / `Passw0rd!` |
| Exchange + DLX | `services/trip-service/.../infra/RabbitConfig.java` |
| Queues + bindings | `services/trip-service/.../infra/TripQueues.java` |
| Consumer | `services/trip-service/.../infra/TripListeners.java` |
| Outbox pattern | `services/trip-service/.../infra/OutboxPublisher.java` |
| Idempotency | `services/trip-service/.../infra/ProcessedEvents.java` |
| State machine | `services/trip-service/.../domain/TripStateMachine.java` |
| Ledger | `services/payment-service/.../service/PaymentService.java` |
| Fare maths | `services/payment-service/.../domain/FareCalculator.java` |
| Matching score | `services/matching-service/.../service/MatchingService.java` |
| Hybrid search + RRF | `services/rag-service/app/retrieval.py` |
| Prompt injection guard | `services/rag-service/app/generation.py` |
| Tool security | `services/rag-service/app/tools.py` |
| Frozen contracts | `CONTRACTS.md` |
| Ports table | `CONTRACTS.md` §1 |

**The seven failure mechanisms, in one line each:**

1. **Outbox** — state change and event in one transaction, so they cannot disagree
2. **Idempotent consumers** —  table, at-least-once made safe
3. **Dead letter queues** — a poison message parks instead of looping forever
4. **Circuit breakers** — 50% failures over 20 calls opens for 10 seconds
5. **Fail-open rate limiting** — Redis down loses protection, not the platform
6. **Optimistic locking** — , one winner, no deadlock
7. **Selective retries** — retry a dropped connection, never a 404

**Three sentences to memorise:**

1. *"One topic exchange, a queue per consumer per event, and a dead-letter queue behind
   every one of them."*
2. *"The transactional outbox means the state change and the event are one database
   transaction — they cannot disagree."*
3. *"RRF only reads positions, so it needs no weighting factor between two scores that
   live on incomparable scales."*
