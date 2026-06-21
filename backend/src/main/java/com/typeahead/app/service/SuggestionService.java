package com.typeahead.app.service;

import com.typeahead.app.cache.CacheRouterService;
import com.typeahead.app.dto.SuggestionDto;
import com.typeahead.app.model.SearchQuery;
import com.typeahead.app.repository.SearchQueryRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Implements the cache-aside pattern for the /suggest endpoint:
 *   1. Normalize and validate the prefix.
 *   2. Look up the result in the Redis cache (routed via consistent hashing).
 *   3. On miss, query Postgres (LIKE 'prefix%' against the indexed column),
 *      then populate the cache for next time.
 *
 * Caching strategy note: we only cache prefixes of length 1-3. Longer
 * prefixes are highly specific (low reuse across users) and the Postgres
 * index scan for them is already narrow/fast, so caching them has a poor
 * hit-rate-to-memory-cost ratio. Short prefixes (1-3 chars) are hit by
 * almost every user typing any query starting with that prefix, so they
 * get the highest cache leverage. This also keeps invalidation bounded
 * (see CacheRouterService.invalidatePrefixesOf).
 */
@Slf4j
@Service
public class SuggestionService {

    private static final int RESULT_LIMIT = 10;
    private static final int MAX_CACHEABLE_PREFIX_LEN = 3;

    private final SearchQueryRepository repository;
    private final CacheRouterService cacheRouter;

    @Value("${typeahead.trending.recency-boost-factor}")
    private int recencyBoostFactor;

    private final AtomicLong cacheHits = new AtomicLong();
    private final AtomicLong cacheMisses = new AtomicLong();

    public SuggestionService(SearchQueryRepository repository, CacheRouterService cacheRouter) {
        this.repository = repository;
        this.cacheRouter = cacheRouter;
    }

    public List<SuggestionDto> getSuggestions(String rawPrefix, boolean recencyAware) {
        String prefix = normalize(rawPrefix);
        if (prefix.isEmpty()) {
            return List.of();
        }

        String mode = recencyAware ? "recency" : "basic";
        boolean cacheable = prefix.length() <= MAX_CACHEABLE_PREFIX_LEN;

        if (cacheable) {
            CacheRouterService.CacheLookupResult cached = cacheRouter.get(mode, prefix);
            if (cached.hit()) {
                cacheHits.incrementAndGet();
                return cached.data();
            }
        }

        cacheMisses.incrementAndGet();
        List<SearchQuery> rows = recencyAware
                ? repository.findTopByPrefixRecencyAware(prefix, RESULT_LIMIT, recencyBoostFactor)
                : repository.findTopByPrefixOrderByTotalCount(prefix, RESULT_LIMIT);

        List<SuggestionDto> result = rows.stream().map(this::toDto).toList();

        if (cacheable) {
            cacheRouter.put(mode, prefix, result);
        }

        return result;
    }

    public List<SuggestionDto> getTrending(int limit) {
        return repository.findGlobalTrending(limit, recencyBoostFactor)
                .stream().map(this::toDto).toList();
    }

    private SuggestionDto toDto(SearchQuery q) {
        long score = q.getTotalCount() + (q.getRecentCount() * recencyBoostFactor);
        return new SuggestionDto(q.getQuery(), q.getTotalCount(), q.getRecentCount(), score);
    }

    private String normalize(String raw) {
        if (raw == null) return "";
        return raw.trim().toLowerCase();
    }

    public record CacheStats(long hits, long misses, double hitRate) {}

    public CacheStats getCacheStats() {
        long h = cacheHits.get();
        long m = cacheMisses.get();
        double rate = (h + m) == 0 ? 0.0 : (double) h / (h + m);
        return new CacheStats(h, m, rate);
    }
}
