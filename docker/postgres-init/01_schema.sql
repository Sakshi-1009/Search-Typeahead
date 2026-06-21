-- 01_schema.sql
-- Schema for the search typeahead system.
--
-- Key design decision: we use a B-tree index with text_pattern_ops on the
-- `query` column. Postgres's default B-tree index cannot be used for
-- LIKE 'prefix%' queries efficiently under non-C locales, because
-- collation-aware sorting doesn't match byte-wise prefix matching.
-- text_pattern_ops builds the index using raw byte comparisons instead,
-- which makes `WHERE query LIKE 'prefix%'` a fast index range scan
-- (O(log n) + matches) instead of a full table scan.

CREATE TABLE IF NOT EXISTS search_queries (
    id              BIGSERIAL PRIMARY KEY,
    query           TEXT NOT NULL UNIQUE,
    total_count     BIGINT NOT NULL DEFAULT 0,
    recent_count    BIGINT NOT NULL DEFAULT 0,
    last_searched_at TIMESTAMP NOT NULL DEFAULT now(),
    created_at      TIMESTAMP NOT NULL DEFAULT now(),
    updated_at      TIMESTAMP NOT NULL DEFAULT now()
);

-- Hibernate's SequenceGenerator (see SearchQuery.java) is configured with
-- allocationSize=500, meaning the app reserves 500 IDs per round-trip to
-- the sequence instead of one round-trip per row - this is what makes
-- bulk JDBC batch inserts (DatasetLoader) fast. The sequence's own
-- INCREMENT BY must match, or Hibernate's local ID counter and Postgres's
-- actual sequence value would drift out of sync.
ALTER SEQUENCE search_queries_id_seq INCREMENT BY 500;

-- Prefix-search index (the core lookup path for /suggest)
CREATE INDEX IF NOT EXISTS idx_search_queries_prefix
    ON search_queries (query text_pattern_ops);

-- Helps trending queries that filter/sort by recent_count
CREATE INDEX IF NOT EXISTS idx_search_queries_recent_count
    ON search_queries (recent_count DESC);

CREATE INDEX IF NOT EXISTS idx_search_queries_total_count
    ON search_queries (total_count DESC);

-- Table to log every batch flush, purely for the performance report
-- (demonstrates write reduction from batching).
CREATE TABLE IF NOT EXISTS batch_flush_log (
    id              BIGSERIAL PRIMARY KEY,
    flushed_at      TIMESTAMP NOT NULL DEFAULT now(),
    distinct_queries INT NOT NULL,
    total_increments BIGINT NOT NULL,
    trigger_reason  TEXT NOT NULL -- 'SIZE' or 'TIMER'
);
