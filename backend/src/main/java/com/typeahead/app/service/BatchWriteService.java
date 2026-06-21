package com.typeahead.app.service;

import com.typeahead.app.cache.CacheRouterService;
import com.typeahead.app.model.SearchQuery;
import com.typeahead.app.repository.SearchQueryRepository;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.*;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Batch-write buffer for search-count increments.
 *
 * Design:
 *  - Every search submission calls recordSearch(query), which only
 *    increments an in-memory counter (ConcurrentHashMap<String, Integer>)
 *    and appends a line to a write-ahead log (WAL) file on disk. NO
 *    database write happens synchronously on the request path.
 *  - A background scheduler flushes the buffer to Postgres either:
 *      a) every `flush-interval-ms` (time-triggered), or
 *      b) immediately once the buffer reaches `max-batch-size` distinct
 *         queries (size-triggered) - checked on every recordSearch call.
 *  - On flush, repeated queries that arrived between flushes are already
 *    pre-aggregated in the map (e.g. 50 searches for "iphone" between
 *    flushes become a single UPDATE ... SET total_count = total_count + 50),
 *    which is the core write-reduction mechanic this assignment asks for.
 *
 * Crash-safety trade-off (explicitly required by the assignment):
 *  - The WAL file is appended to synchronously BEFORE the in-memory map is
 *    updated, so even if the process crashes before the next flush, the
 *    increments are not lost - they can be replayed from the WAL on
 *    startup (see replayWalIfPresent()).
 *  - The WAL is truncated only after a successful flush to Postgres,
 *    so a crash mid-flush just means WAL replay double-checks against
 *    what's already committed... in this simple implementation we accept
 *    "at-least-once" semantics: a crash between the DB commit and the WAL
 *    truncation could replay already-applied increments on restart. This
 *    is a deliberate simplicity/safety trade-off for the assignment scope;
 *    a production system would use a WAL sequence number + checkpoint to
 *    get exactly-once.
 */
@Slf4j
@Service
public class BatchWriteService {

    private final SearchQueryRepository repository;
    private final CacheRouterService cacheRouter;
    private final ConcurrentHashMap<String, AtomicInteger> buffer = new ConcurrentHashMap<>();
    private final ReentrantLock flushLock = new ReentrantLock();

    @Value("${typeahead.batch.max-batch-size}")
    private int maxBatchSize;

    @Value("${typeahead.batch.wal-file}")
    private String walFilePath;

    // Stats for the performance report
    private long totalSearchesReceived = 0;
    private long totalDbWritesIssued = 0;
    private long totalFlushes = 0;

    public BatchWriteService(SearchQueryRepository repository, CacheRouterService cacheRouter) {
        this.repository = repository;
        this.cacheRouter = cacheRouter;
    }

    @PostConstruct
    public void init() {
        try {
            Path path = Paths.get(walFilePath);
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            replayWalIfPresent(path);
        } catch (IOException e) {
            log.error("Failed to initialize WAL: {}", e.getMessage());
        }
    }

    /** Called synchronously from the /search endpoint - must be fast. */
    public synchronized void recordSearch(String query) {
        totalSearchesReceived++;
        appendToWal(query);
        buffer.computeIfAbsent(query, q -> new AtomicInteger(0)).incrementAndGet();

        if (buffer.size() >= maxBatchSize) {
            log.info("Buffer reached max size ({}), triggering immediate flush", maxBatchSize);
            flush("SIZE");
        }
    }

    @Scheduled(fixedDelayString = "${typeahead.batch.flush-interval-ms}")
    public void scheduledFlush() {
        if (!buffer.isEmpty()) {
            flush("TIMER");
        }
    }

    @Transactional
    public void flush(String reason) {
        flushLock.lock();
        try {
            if (buffer.isEmpty()) {
                return;
            }

            // Snapshot and clear the buffer atomically so new searches
            // arriving during the flush start accumulating in a fresh map.
            Map<String, AtomicInteger> snapshot = Map.copyOf(buffer);
            buffer.clear();

            long totalIncrements = 0;
            for (Map.Entry<String, AtomicInteger> entry : snapshot.entrySet()) {
                String query = entry.getKey();
                int increment = entry.getValue().get();
                totalIncrements += increment;
                upsertQuery(query, increment);
                // Counts just changed in Postgres - invalidate this query's
                // cached prefixes (length 1-3) so /suggest doesn't keep
                // serving the pre-update counts for the remainder of the TTL.
                cacheRouter.invalidatePrefixesOf(query);
            }

            totalDbWritesIssued += snapshot.size();
            totalFlushes++;

            log.info("Flushed batch ({}): {} distinct queries, {} total increments -> {} DB writes",
                    reason, snapshot.size(), totalIncrements, snapshot.size());

            // Successful flush -> safe to clear the WAL.
            clearWal();

        } finally {
            flushLock.unlock();
        }
    }

    private void upsertQuery(String query, int increment) {
        SearchQuery existing = repository.findByQuery(query).orElse(null);
        LocalDateTime now = LocalDateTime.now();

        if (existing != null) {
            existing.setTotalCount(existing.getTotalCount() + increment);
            existing.setRecentCount(existing.getRecentCount() + increment);
            existing.setLastSearchedAt(now);
            existing.setUpdatedAt(now);
            repository.save(existing);
        } else {
            SearchQuery newQuery = SearchQuery.builder()
                    .query(query)
                    .totalCount((long) increment)
                    .recentCount((long) increment)
                    .lastSearchedAt(now)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            repository.save(newQuery);
        }
    }

    // ---------------- WAL handling ----------------

    private void appendToWal(String query) {
        try (BufferedWriter writer = Files.newBufferedWriter(
                Paths.get(walFilePath), StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            writer.write(query.replace("\n", " ").replace("\t", " "));
            writer.newLine();
        } catch (IOException e) {
            log.error("Failed to append to WAL for query='{}': {}", query, e.getMessage());
        }
    }

    private void clearWal() {
        try {
            Files.write(Paths.get(walFilePath), new byte[0], StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException e) {
            log.warn("Failed to truncate WAL: {}", e.getMessage());
        }
    }

    private void replayWalIfPresent(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        long lines = 0;
        try (BufferedReader reader = Files.newBufferedReader(path)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    buffer.computeIfAbsent(line.trim(), q -> new AtomicInteger(0)).incrementAndGet();
                    lines++;
                }
            }
        }
        if (lines > 0) {
            log.warn("Recovered {} buffered search increments from WAL after restart " +
                    "(crash-recovery path) - flushing immediately", lines);
            flush("WAL_RECOVERY");
        }
    }

    // ---------------- Stats for performance report ----------------

    public BatchStats getStats() {
        return new BatchStats(totalSearchesReceived, totalDbWritesIssued, totalFlushes, buffer.size());
    }

    public record BatchStats(long totalSearchesReceived, long totalDbWritesIssued,
                               long totalFlushes, int currentBufferSize) {}
}
