# RAG Chatbot Service

FastAPI service on port **8000**, database **`pathayam_rag`** (PostgreSQL + `pgvector`).
Answers rider and driver questions from a markdown corpus, with citations, streaming, and
tools that read the caller's own live data.

## Running it

```bash
python -m venv .venv && . .venv/Scripts/activate      # Python 3.11
pip install torch --index-url https://download.pytorch.org/whl/cpu
pip install -r requirements-dev.txt
cp .env.example .env                                   # then fill in an LLM key
```

One of `ANTHROPIC_API_KEY` or `GROQ_API_KEY` is required; the service refuses to start
without either, naming both. Anthropic is used when its key is set. Groq speaks the
OpenAI chat-completions shape rather than the Messages API, so `app/llm.py` translates
requests and responses and the generator keeps one client contract.

### Groq free-tier limits

They are the one thing that bites during a demo, so they are worth knowing:

| Limit | Where it applies | What the client does |
|---|---|---|
| Tokens per minute | per key, per model | rotates to the next key, then waits out the server's `retry-after` |
| Tokens per day | per key, per model | rotates; a spent key stays spent until the window rolls |
| Unparseable tool call (400) | per request | retries — sampling produced it, so the next attempt usually works |
| Dropped connection | per request | retries |

A chat turn costs roughly 2 000 input tokens, and the per-minute ceiling on the free tier
is 12 000, so about six turns a minute per key. `GROQ_API_KEY` is comma-separated: keys
from different organisations have independent budgets and the client walks the list on a
429. Past that the request is a 503 with the provider's own message in the log.

`GROQ_RETRY_PAUSE_SECONDS` (default 4) caps how long a request will sit waiting for a
window to clear. Raising it rescues more turns at the cost of a slower one.

`GROQ_MODEL` defaults to `openai/gpt-oss-120b`, which has daily headroom the demo does
not exhaust. `llama-3.3-70b-versatile` answers as well and is a one-variable swap;
`llama-3.1-8b-instant` is not — it invents tool names that were never offered.

Three processes, in this order:

```bash
uvicorn mock_backend:app --port 8090      # stands in for packages A, B and C
uvicorn app.main:app --port 8000 --reload
python -m app.ingest                      # or POST /assistant/admin/ingest as ADMIN
```

`GET /health` returns `{"status":"UP","model":"all-MiniLM-L6-v2","dim":384,"chunks":33}`
once the corpus is in.

The whole stack, including Postgres, is one command from the repository root:

```bash
docker compose up -d --build
```

### Tests

```bash
pytest                       # 306 tests
pytest -m "not integration"  # skips the ones that need Docker
pytest --cov=app             # 99% on app/
```

The integration tests start a real `pgvector/pgvector:pg16` through Testcontainers.
SQLite cannot stand in: the HNSW index, the generated `tsvector` column and the
`COALESCE` unique index are the things under test. Without Docker they skip rather than
silently pass.

Two live tests hit whichever provider is configured and skip when neither key is set
(`pytest -m live`). They assert only that `stop_reason` is valid, so a contract change is
eventually caught without making the suite cost money or flake.

## Design notes

### Why HNSW and not IVFFlat

`IVFFlat` builds its cluster centroids when the index is created. A fresh migration
creates the index on an empty table, so the centroids are computed from nothing and
recall stays poor **forever, silently** — no error, no warning, just quietly bad
retrieval. HNSW has no training step, so it is correct regardless of when it is built.

### The index-order trap

`ORDER BY embedding <=> :qvec` ascending uses the index. `ORDER BY 1 - (embedding <=>
:qvec)` descending returns exactly the same rows and does not — Postgres cannot see
through the arithmetic. Measured on the seeded corpus:

```
EXPLAIN (ANALYZE, COSTS OFF) SELECT c.id FROM chunks c
  ORDER BY c.embedding <=> $1 LIMIT 20;

 Limit (actual rows=20 loops=1)
   ->  Index Scan using ix_chunks_embedding_hnsw on chunks c (actual rows=20 loops=1)
         Order By: (embedding <=> $0)
```

The arithmetic form falls back to a sequential scan on the same data.
`test_d25_the_vector_query_uses_the_hnsw_index` asserts both halves, so the fast form
cannot regress into the slow one unnoticed.

### Why reciprocal rank fusion rather than adding the scores

Cosine similarity runs 0–1 and `ts_rank` runs on an unbounded, corpus-dependent scale.
Adding or averaging them needs a weighting factor that cannot be derived from anything —
it is a fudge tuned until the demo looks right. RRF only reads *positions*:

```
score(chunk) = Σ over the lists containing it of 1 / (60 + rank)
```

A chunk ranked 1 by vector search and 2 by keyword search scores
`1/61 + 1/62 = 0.032522`. Ties break on `chunk_id`, so the ordering is deterministic.

### The similarity floor

Below a cosine similarity of **0.22** a chunk is noise, and returning it would let the
model answer a question the corpus does not cover. Measured top-1 similarity by query
kind against this corpus:

| Query kind | Top-1 similarity |
|---|---|
| English questions the corpus answers | 0.32 – 0.71 |
| Bengali questions the corpus answers | 0.26 – 0.27 |
| Gibberish and off-topic questions | −0.00 – 0.19 |

0.22 sits in the gap. `test_the_similarity_floor_sits_between_real_and_junk_queries`
fails if the corpus or the model ever closes it, and says which side moved.

### Why the search is hybrid

A Bengali question tokenises to nothing under `plainto_tsquery('english', …)`, so the
keyword side contributes zero hits and the vector side carries the query alone. The
reverse case is an exact term like a licence plate, where the embedding is weak and the
keyword side is decisive. Both are covered by tests.

### Prompt caching

The system prompt is byte-stable and carries the cache breakpoint; the retrieved chunks
sit *after* it, because anything above a breakpoint invalidates it and the chunks change
on every request. `cacheReadInputTokens` is reported on every response and stored on the
`messages` row, so the cache-hit curve over a conversation can be plotted from the
database.

### Cross-user isolation

Two independent defences, both required:

1. Every retrieval query carries `AND (c.user_id IS NULL OR c.user_id = :caller_id)`.
2. Every tool call goes out with the caller's own token, so the backend's ownership
   check is a second gate — a prompt-injected `trip_id` belonging to someone else comes
   back `404` and becomes `{"error": "not_found"}`.

No tool schema contains a `user_id`, `rider_id` or `driver_id` field, so the model is
never even offered the chance to supply one; the handler strips them anyway.

### Known limitations

- The in-process rate limiter is per-process. Two replicas behind the gateway would each
  allow 20 requests a minute. A shared Redis bucket is the fix if this is ever scaled out.
- Personal trip documents are written by `POST /assistant/admin/index-trip`, called from
  the seed script, rather than by consuming `trip.completed` from RabbitMQ. Consuming
  AMQP from Python would mean adding `aio-pika`, a dependency this service needs for
  nothing else.
- `token_count` is `len(content) // 4`, an approximation used only for context
  budgeting. `tiktoken` is OpenAI's tokenizer and is wrong for Claude.
