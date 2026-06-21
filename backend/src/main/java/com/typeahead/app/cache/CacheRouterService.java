package com.typeahead.app.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.typeahead.app.dto.SuggestionDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Routes suggestion-cache reads/writes to the correct logical Redis node
 * using the ConsistentHashRing, based on the prefix being queried.
 *
 * Cache key scheme:
 *   suggest:basic:<prefix>     -> JSON list of SuggestionDto (basic ranking)
 *   suggest:recency:<prefix>   -> JSON list of SuggestionDto (recency-aware ranking)
 *
 * Every cache entry has a TTL (typeahead.cache.suggestion-ttl-seconds) so
 * stale results naturally expire rather than being cached forever. We also
 * support explicit invalidation (used after a query's counts change
 * significantly, e.g. on batch flush) by deleting matching prefix keys.
 */
@Slf4j
@Service
public class CacheRouterService {

    private final Map<String, RedisTemplate<String, String>> nodeTemplates;
    private final ConsistentHashRing ring;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${typeahead.cache.suggestion-ttl-seconds}")
    private long suggestionTtlSeconds;

    public CacheRouterService(@org.springframework.beans.factory.annotation.Qualifier("redisNodeTemplates") Map<String, RedisTemplate<String, String>> redisNodeTemplates,
                                ConsistentHashRing consistentHashRing) {
        this.nodeTemplates = redisNodeTemplates;
        this.ring = consistentHashRing;
    }

    public record CacheLookupResult(boolean hit, String node, List<SuggestionDto> data) {}

    private String buildKey(String mode, String prefix) {
        return "suggest:" + mode + ":" + prefix;
    }

    public CacheLookupResult get(String mode, String prefix) {
        String cacheKey = buildKey(mode, prefix);
        String ownerNode = ring.getNodeForKey(cacheKey);
        RedisTemplate<String, String> template = nodeTemplates.get(ownerNode);

        try {
            String json = template.opsForValue().get(cacheKey);
            if (json == null) {
                return new CacheLookupResult(false, ownerNode, null);
            }
            SuggestionDto[] arr = objectMapper.readValue(json, SuggestionDto[].class);
            return new CacheLookupResult(true, ownerNode, List.of(arr));
        } catch (Exception e) {
            log.warn("Cache read failed for key={} on node={}: {}", cacheKey, ownerNode, e.getMessage());
            return new CacheLookupResult(false, ownerNode, null);
        }
    }

    public void put(String mode, String prefix, List<SuggestionDto> suggestions) {
        String cacheKey = buildKey(mode, prefix);
        String ownerNode = ring.getNodeForKey(cacheKey);
        RedisTemplate<String, String> template = nodeTemplates.get(ownerNode);

        try {
            String json = objectMapper.writeValueAsString(suggestions);
            template.opsForValue().set(cacheKey, json, suggestionTtlSeconds, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("Cache write failed for key={} on node={}: {}", cacheKey, ownerNode, e.getMessage());
        }
    }

    /**
     * Invalidates cached suggestions for every prefix of the given query
     * across both ranking modes. Called after a batch flush updates counts,
     * so suggestion results don't serve stale counts for the TTL duration.
     *
     * Note: we only invalidate prefixes of length 1..3 by design (see
     * SuggestionService) since those are the only ones cached, keeping
     * invalidation cheap (max 6 deletes per affected query).
     */
    public void invalidatePrefixesOf(String query) {
        int maxPrefixLen = Math.min(3, query.length());
        for (int len = 1; len <= maxPrefixLen; len++) {
            String prefix = query.substring(0, len);
            for (String mode : List.of("basic", "recency")) {
                String cacheKey = buildKey(mode, prefix);
                String ownerNode = ring.getNodeForKey(cacheKey);
                nodeTemplates.get(ownerNode).delete(cacheKey);
            }
        }
    }

    /** Used by GET /cache/debug to show routing + hit/miss without consuming a real lookup. */
    public DebugInfo debugRoute(String mode, String prefix) {
        String cacheKey = buildKey(mode, prefix);
        String ownerNode = ring.getNodeForKey(cacheKey);
        RedisTemplate<String, String> template = nodeTemplates.get(ownerNode);
        boolean exists = Boolean.TRUE.equals(template.hasKey(cacheKey));
        Long ttl = exists ? template.getExpire(cacheKey, TimeUnit.SECONDS) : null;
        return new DebugInfo(cacheKey, ownerNode, exists, ttl, ring.getPhysicalNodes());
    }

    public record DebugInfo(String cacheKey, String ownerNode, boolean hit, Long ttlSeconds,
                              List<String> allNodes) {}
}
