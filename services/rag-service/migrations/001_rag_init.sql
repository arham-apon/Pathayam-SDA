CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE documents (
    id           UUID PRIMARY KEY,
    source       VARCHAR(200) NOT NULL,      -- e.g. 'corpus/fare-policy.md'
    title        VARCHAR(200) NOT NULL,
    doc_type     VARCHAR(30)  NOT NULL,      -- POLICY | FAQ | GUIDE | PERSONAL
    user_id      UUID,                       -- NULL = public corpus; non-null = private to one user
    content_hash CHAR(64)     NOT NULL,      -- sha256 of the raw text
    version      INT          NOT NULL DEFAULT 1,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_doc_type CHECK (doc_type IN ('POLICY','FAQ','GUIDE','PERSONAL'))
);

-- COALESCE, because NULL is never equal to NULL in a unique index: without it the same
-- public document can be inserted a hundred times and Postgres will not complain.
CREATE UNIQUE INDEX uq_documents_source_user ON documents(source, COALESCE(user_id, '00000000-0000-0000-0000-000000000000'::uuid));

CREATE TABLE chunks (
    id           UUID PRIMARY KEY,
    document_id  UUID         NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
    user_id      UUID,                       -- denormalised from documents; NULL = public
    chunk_index  INT          NOT NULL,
    content      TEXT         NOT NULL,
    token_count  INT          NOT NULL,
    heading_path VARCHAR(300),               -- 'Fare Policy > Cancellation > After arrival'
    embedding    vector(384)  NOT NULL,      -- DIMENSION IS FROZEN AT 384
    tsv          tsvector GENERATED ALWAYS AS (to_tsvector('english', content)) STORED,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_chunk_position UNIQUE (document_id, chunk_index),
    CONSTRAINT ck_chunk_nonempty CHECK (length(trim(content)) > 0)
);

-- HNSW, not IVFFlat. IVFFlat builds its cluster centroids when the index is created;
-- created on the empty table a fresh migration leaves behind, those centroids are
-- meaningless and recall stays poor forever, silently. HNSW has no training step.
CREATE INDEX ix_chunks_embedding_hnsw ON chunks
    USING hnsw (embedding vector_cosine_ops) WITH (m = 16, ef_construction = 64);
CREATE INDEX ix_chunks_tsv   ON chunks USING gin (tsv);
CREATE INDEX ix_chunks_user  ON chunks (user_id);

CREATE TABLE conversations (
    id          UUID PRIMARY KEY,
    user_id     UUID        NOT NULL,
    title       VARCHAR(160),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_conversations_user ON conversations(user_id, updated_at DESC);

CREATE TABLE messages (
    id              UUID PRIMARY KEY,
    conversation_id UUID        NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    role            VARCHAR(12) NOT NULL,    -- user | assistant
    content         TEXT        NOT NULL,
    citations       JSONB       NOT NULL DEFAULT '[]'::jsonb,
    tool_calls      JSONB       NOT NULL DEFAULT '[]'::jsonb,
    input_tokens    INT,
    output_tokens   INT,
    latency_ms      INT,
    stop_reason     VARCHAR(24),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_msg_role CHECK (role IN ('user','assistant'))
);
CREATE INDEX ix_messages_conv ON messages(conversation_id, created_at);

CREATE TABLE ingest_runs (
    id            UUID PRIMARY KEY,
    started_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at   TIMESTAMPTZ,
    documents_seen INT NOT NULL DEFAULT 0,
    documents_changed INT NOT NULL DEFAULT 0,
    chunks_written INT NOT NULL DEFAULT 0,
    status        VARCHAR(12) NOT NULL DEFAULT 'RUNNING',
    error         TEXT
);
