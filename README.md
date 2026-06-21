# Search Typeahead System

**HLD101 Assignment — SST-2028**

A search typeahead system with prefix suggestions, search submission, trending
searches, a consistent-hashed distributed Redis cache, and batched database
writes — built with **Spring Boot, PostgreSQL, Redis, React, and Docker**.

---

## 1. Quick Start

### Prerequisites
- Docker + Docker Compose
- Python 3.8+ (only needed once, to prepare the dataset)

### Run it

```bash
# 1. Clone / unzip the project, then from the project root:

# 2. Prepare the dataset (only needs to be done once — produces
#    data/queries_seed.csv from the raw AOL search log)
cd data-pipeline
python3 process_dataset.py
cd ..

# 3. Start everything
docker compose up --build
```

> **Windows / PowerShell users:** `&&` is not a valid statement separator in
> PowerShell — run each command on its own line as shown above (not chained
> with `&&`), and use `python` instead of `python3` if that's what's on your
> PATH. You'll also need
> [Docker Desktop](https://www.docker.com/products/docker-desktop/)
> installed and running (with WSL2 enabled) before `docker compose` will
> work — there is no separate Docker install step in this repo.

Then open:
- **Frontend**: http://localhost:3000
- **Backend API**: http://localhost:8080
- **Postgres**: localhost:5432 (`typeahead_user` / `typeahead_pass`, db `typeahead`)
- **Redis nodes**: localhost:6379, 6380, 6381 (node1, node2, node3)

On first backend startup, the dataset (~115k unique queries) is bulk-loaded
into Postgres automatically. This takes roughly 15-30 seconds. Subsequent
restarts skip loading since the table is no longer empty.

---

## 2. Dataset

**Source**: [AOL Search Query Log](https://en.wikipedia.org/wiki/AOL_search_log)
(`user-ct-test-collection-02.txt`) — a widely used public dataset of real,
anonymized user search queries with timestamps, originally released for
search research (the file in this submission was provided as
`typeahead-dataset.zip`).

Raw format (tab-separated): `AnonID, Query, QueryTime, ItemRank, ClickURL`

This is **not already in `query, count` form** — it's a raw event log (one
row per search event). `data-pipeline/process_dataset.py` aggregates it:

1. Reads the first 300,000 raw log rows (a deliberate subset — see §8 for
   why the full 3.6M rows weren't necessary).
2. Lowercases and filters junk entries (empty strings, the literal `-`
   placeholder AOL uses for blank queries, and absurdly long strings).
3. Groups by exact query text, counting occurrences → `total_count`.
4. Computes `recent_count`: occurrences within the **last 7 days of the
   dataset's own time range** (the dataset's "now" is the max timestamp in
   the sample, since the data itself is from March-May 2006). This
   simulates "recent activity" for the trending feature using real
   timestamp data rather than synthetic data.
5. Records `last_searched_at` per query.

Output: `data/queries_seed.csv` — **114,603 unique queries**, comfortably
above the assignment's 100,000 minimum.

To regenerate with more rows, edit `SAMPLE_ROWS` in `process_dataset.py`.

---

## 3. Architecture

```
┌─────────────┐      ┌──────────────────┐      ┌─────────────────────┐
│   React UI  │─────▶│  Spring Boot API │─────▶│  Consistent Hash     │
│ (port 3000) │      │   (port 8080)    │      │  Ring (in-process)   │
└─────────────┘      └────────┬─────────┘      └──────────┬───────────┘
                               │                            │
                 ┌─────────────┼────────────────────────────┤
                 │             │                            │
                 ▼             ▼                ┌───────────┴──────────┐
        ┌─────────────┐ ┌─────────────┐         │   routes prefix-key   │
        │  Batch Write │ │  PostgreSQL │         │   to one of 3 nodes   │
        │   Buffer     │ │  (source of │         └───────────┬──────────┘
        │ (in-memory + │ │   truth)    │                     │
        │   WAL file)  │ └─────────────┘        ┌────────────┼────────────┐
        └──────┬───────┘                        ▼            ▼            ▼
               │                          ┌──────────┐ ┌──────────┐ ┌──────────┐
               ▼ (periodic flush)         │  Redis   │ │  Redis   │ │  Redis   │
        ┌─────────────┐                   │  node1   │ │  node2   │ │  node3   │
        │  PostgreSQL │                   └──────────┘ └──────────┘ └──────────┘
        └─────────────┘
```

### Request flow: `GET /suggest?q=ipho`
1. Normalize prefix (`trim().toLowerCase()`).
2. If prefix length ≤ 3, compute its cache key (`suggest:basic:ipho` or
   `suggest:recency:ipho`) and ask the `ConsistentHashRing` which Redis node
   owns it.
3. Check that node for the key.
   - **Hit** → deserialize and return (no DB hit at all).
   - **Miss** → query Postgres (`LIKE 'ipho%'` against an indexed column),
     populate the cache with a TTL, return the result.

### Request flow: `POST /search`
1. Backend immediately returns `{ "message": "Searched" }`.
2. The query is appended to an on-disk write-ahead log (WAL) and an
   in-memory counter is incremented — **no synchronous DB write**.
3. A background scheduler flushes the buffer to Postgres periodically (or
   immediately if the buffer hits a size threshold), aggregating repeated
   queries into a single `UPDATE` per query.

---

## 4. Why Postgres `LIKE 'prefix%'` instead of a precomputed trie?

We considered precomputing every 1-4 character prefix into Redis sorted
sets at load time (trie-like). We chose **Postgres prefix queries with a
`text_pattern_ops` B-tree index** instead, because:

- Postgres's *default* B-tree index can't serve `LIKE 'prefix%'` as an
  index scan under non-C locales — collation-aware ordering doesn't match
  byte-wise prefix matching. `text_pattern_ops` builds the index using raw
  byte comparisons specifically so prefix queries become an efficient
  index range scan instead of a sequential scan. See
  `docker/postgres-init/01_schema.sql`.
- It avoids exploding storage with precomputed entries for every possible
  prefix substring of 115k+ queries.
- It keeps Redis doing what it's good at — caching **hot** results — rather
  than acting as the source of truth, which simplifies consistency (one
  source of truth, Postgres; Redis is purely a cache-aside layer with TTL
  expiry).
- It makes the **consistent hashing requirement meaningful**: we're
  distributing *cache nodes* for hot prefixes, which is the actual
  systems-design problem the assignment is testing, rather than
  precomputing a static index structure.

Trade-off: very long, very rare prefixes always miss cache and hit
Postgres — but the B-tree index scan is fast even then, and we only cache
short, high-reuse prefixes (length ≤ 3) anyway, since those are the ones
nearly every user typing types through.

---

## 5. Consistent Hashing

Implemented in `backend/.../cache/ConsistentHashRing.java`.

**Why not `hash(key) % numNodes`?** With modulo hashing, adding or removing
a single node remaps almost every key to a different node (because
`numNodes` changes), causing the entire cache to go cold at once during any
scaling event.

**How it works**: both cache nodes and keys are hashed onto a ring
(0 to 2⁶⁴-1, using MD5). A key is owned by the first node found walking
clockwise from the key's position. Removing or adding a node only
remaps the keys between that node and its neighbor — roughly `1/N` of all
keys, not all of them.

**Virtual nodes**: each physical node (`redis-node1`, `redis-node2`,
`redis-node3`) is hashed 150 times (`node1#VN0`, `node1#VN1`, ...) and each
hash is placed on the ring. Without this, a node could randomly "own" a
disproportionately large arc of the ring just from the luck of a single
hash value. 150 virtual nodes per physical node gives a much more even key
distribution — verified in `ConsistentHashRingTest.java`, which asserts
each node receives close to its ideal 1/3 share across 10,000 sampled
keys, and that removing a node remaps roughly 1/3 (not 100%) of keys.

You can observe this live: `GET /cache/debug?prefix=ip` tells you exactly
which node (`redis-node1`, `2`, or `3`) owns that prefix's cache key and
whether it's currently a hit or miss — also visualized in the frontend's
live hash-ring panel as you type.

---

## 6. Trending Searches (recency-aware ranking)

**Basic ranking** (60% baseline): `ORDER BY total_count DESC`.

**Enhanced ranking** (20% bonus): blended score —

```
score = total_count + (recent_count × RECENCY_BOOST_FACTOR)
```

with `RECENCY_BOOST_FACTOR = 8` (configurable via
`typeahead.trending.recency-boost-factor`).

- **How recent activity is tracked**: `recent_count` is a running counter
  of searches within the last `N` days (default 7,
  `typeahead.trending.recency-window-days`). It's incremented alongside
  `total_count` on every batch flush.
- **How it affects ranking**: a query with steady moderate recent traffic
  can out-rank an old, larger all-time count, because each recent search
  is worth 8x as much in the score as an old one.
- **Avoiding permanent over-ranking**: a scheduled job
  (`RecencyDecayJob`, runs every 10 minutes) resets `recent_count` to 0 for
  any query whose `last_searched_at` has fallen outside the recency window.
  This is a deliberate "cliff" decay (count drops to 0 the moment it exits
  the window) rather than smooth exponential decay — simpler to implement
  and reason about, at the cost of a sudden rather than gradual ranking
  drop. A query that spiked once and went quiet for a week loses its boost
  entirely rather than slowly fading.
- **Cache invalidation on ranking change**: rather than recomputing and
  re-caching on every count change (expensive), we rely on a short TTL
  (`typeahead.cache.suggestion-ttl-seconds=300`, 5 minutes) for natural
  expiry, **plus** explicit invalidation of the affected query's cached
  prefixes (length 1-3) immediately after each batch flush
  (`CacheRouterService.invalidatePrefixesOf`). This bounds staleness to
  whichever is shorter: the TTL or the next batch flush.
- **Trade-offs**: this approach is simple to explain and cheap to compute
  (no separate time-series store, no streaming aggregation), at the cost
  of coarse-grained recency (day-level windows, not minute-level) and a
  decay job that runs on a fixed schedule rather than reactively.

Both rankings are served from the **same** `GET /suggest?q=<prefix>`
endpoint via the `recency=true|false` query parameter, so the demo (and the
frontend's toggle) can show the difference side-by-side on identical data.

---

## 7. Batch Writes

Implemented in `backend/.../service/BatchWriteService.java`.

- Every `POST /search` call only touches an in-memory
  `ConcurrentHashMap<String, AtomicInteger>` and appends one line to a WAL
  file — **no synchronous database write**.
- A scheduler flushes the buffer to Postgres every 5 seconds
  (`typeahead.batch.flush-interval-ms`) **or** immediately if the buffer
  reaches 500 distinct queries (`typeahead.batch.max-batch-size`),
  whichever comes first.
- On flush, repeated queries that arrived between flushes are
  pre-aggregated — e.g. 50 searches for `"iphone"` between flushes become
  **one** `UPDATE search_queries SET total_count = total_count + 50 ...`
  instead of 50 separate writes. This is the core write-reduction
  mechanic.
- `GET /stats/batch` reports `totalSearchesReceived` vs.
  `totalDbWritesIssued`, so the reduction ratio is directly observable.

### Crash-safety trade-off (explicitly required by the assignment)

The WAL file is appended to **before** the in-memory counter is updated, so
if the process crashes before the next scheduled flush, the increments are
recoverable — `BatchWriteService.init()` replays the WAL on startup and
flushes immediately.

This gives us **at-least-once** semantics, not exactly-once: if the process
crashes *between* a successful Postgres commit and the subsequent WAL
truncation, the WAL still contains entries that were already applied, and
they'd be replayed (double-counted) on restart. We accepted this trade-off
deliberately for the assignment's scope — a production system would add a
WAL sequence number and a checkpoint marker to get exactly-once recovery,
which we judged to be unnecessary complexity for a typeahead suggestion
count (a small amount of double-counting after a rare crash doesn't
meaningfully corrupt suggestion rankings).

---

## 8. Why a 300k-row sample instead of the full 3.6M-row log?

The full AOL log is ~3.6M rows / 217MB. We sample the first 300,000 rows
because:
- It already produces **114,603 unique queries** — comfortably above the
  assignment's 100,000 minimum.
- It keeps dataset preparation and the first-run bulk load fast for local
  development and demoing (under a minute end-to-end), rather than several
  minutes for the full file.
- The design (Postgres indexing, caching, consistent hashing, batching)
  doesn't change at all with data volume — only the load time would
  increase. `SAMPLE_ROWS` in `process_dataset.py` is a single constant; set
  it to `None`/remove the cap to process the entire file if larger-scale
  demonstration is wanted.

---

## 9. API Reference

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/suggest?q=<prefix>&recency=<bool>` | Up to 10 prefix-matching suggestions, sorted by basic or recency-aware ranking |
| `POST` | `/search` body `{"query": "..."}` | Records a search (buffered), returns `{"message": "Searched"}` |
| `GET` | `/trending?limit=<n>` | Global trending queries (recency-aware score, not prefix-scoped) |
| `GET` | `/cache/debug?prefix=<p>&recency=<bool>` | Shows which Redis node owns this prefix's cache key and current hit/miss state |
| `GET` | `/stats/batch` | Batch-write stats: searches received vs. DB writes issued |
| `GET` | `/stats/cache` | Cache hit/miss counters and hit rate |
| `GET` | `/actuator/health` | Liveness/readiness probe |

---

## 10. Project Structure

```
typeahead/
├── data-pipeline/
│   └── process_dataset.py       # raw AOL log → queries_seed.csv
├── data/
│   └── queries_seed.csv         # generated dataset (gitignored raw log excluded)
├── docker/
│   └── postgres-init/01_schema.sql
├── backend/                     # Spring Boot service
│   ├── src/main/java/com/typeahead/app/
│   │   ├── cache/                # ConsistentHashRing, CacheRouterService
│   │   ├── service/               # BatchWriteService, SuggestionService, RecencyDecayJob
│   │   ├── repository/            # SearchQueryRepository (native prefix queries)
│   │   ├── controller/            # /suggest, /search, /cache/debug
│   │   ├── config/                 # Redis cluster wiring, CORS, dataset loader
│   │   └── model/ dto/
│   └── src/test/java/...          # ConsistentHashRingTest
├── frontend/                     # React + Vite
│   └── src/components/           # SearchBox, Trending, HashRing
└── docker-compose.yml             # postgres + 3 redis nodes + backend + frontend
```

---

## 11. Performance Report

See [`PERFORMANCE.md`](./PERFORMANCE.md) for latency measurements, cache hit
rate, and write-reduction evidence, including how to reproduce them.

---

## 12. Interface & Monitoring Reference

The system includes a real-time web interface built with React that provides a visual dashboard for all core system behaviors:

### 12.1 Real-Time System Metrics Panel
The sidebar contains a live **System Metrics** panel that polls the backend (`/stats/cache` and `/stats/batch`) every 2 seconds to report:
- **Cache Hit Rate (%)**: Live cache hits and misses tracking.
- **Write Reduction (%)**: Percentage of database write savings achieved by pre-aggregating queries in the in-memory write buffer before flushing to PostgreSQL.
- **Batch Database Writes**: Total queries processed, database writes performed, current buffer size, and total flushes count.

### 12.2 Inline Suggestions Layout
Suggestions are displayed inline in the document flow, shifting page elements dynamically:
- As the user types, up to 10 prefix-matching suggestions are listed inline.
- The **Cache Routing (Hash Ring)** panel remains positioned directly below the suggestions list, preventing overlap and ensuring full legibility.
- Once a query is submitted or cleared, the suggestions hide, and the Cache Routing panel automatically slides back up underneath the search input field.

### 12.3 Consistent Hashing Ring Visualizer
A live interactive SVG hash ring tracks routing in real time:
- Displays nodes (`NODE A`, `NODE B`, `NODE C`) at their respective positions on the 360-degree ring.
- Draws a connecting vector pointing to the selected cache node for the current query prefix (length 1-3).
- Reflects the cache routing result (`CACHE HIT` / `CACHE MISS` / `ROUTING...`).

---

### Reference Interface Screenshots

#### 1. Suggestions List for Prefix 'm'
Shows inline queries, counts, real-time cache hit rate (18.7%), and hash ring connection pointing to `NODE A` (Cache Hit):

![Suggestions for 'm'](./images/suggestions_m.png)

#### 2. Suggestions List for Prefix 'mys'
Displays specific suggestions for prefix `mys`, with the hash ring successfully routing requests to `NODE A` (Cache Hit):

![Suggestions for 'mys'](./images/suggestions_mys.png)

#### 3. Search Submitted View
Shows the page state after submitting the search for `myspace.com`. Suggestions are closed, the cache routing panel slides back up under the input field, and the batch flushes stats reflect database updates (16.7% write reduction):

![Search Submitted](./images/search_submitted.png)

#### 4. Live Website Demo Video (Testing Recording)
The following animated recording demonstrates search query prefix suggestions, consistent hashing routing, and the live system metrics panel update upon search submission:

![Website Demo Recording](./images/demo_recording.webp)


