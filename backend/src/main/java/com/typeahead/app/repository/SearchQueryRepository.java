package com.typeahead.app.repository;

import com.typeahead.app.model.SearchQuery;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface SearchQueryRepository extends JpaRepository<SearchQuery, Long> {

    Optional<SearchQuery> findByQuery(String query);

    /**
     * Basic ranking (60% requirement): sorted purely by all-time total_count.
     *
     * Uses LIKE 'prefix%' which Postgres can satisfy via the
     * text_pattern_ops index (idx_search_queries_prefix) as an
     * efficient index range scan, rather than a sequential scan.
     */
    @Query(value = """
            SELECT * FROM search_queries
            WHERE query LIKE :prefix || '%'
            ORDER BY total_count DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<SearchQuery> findTopByPrefixOrderByTotalCount(@Param("prefix") String prefix,
                                                          @Param("limit") int limit);

    /**
     * Enhanced / recency-aware ranking (20% bonus requirement).
     *
     * Blended score = total_count + (recent_count * boostFactor)
     * computed directly in SQL so the DB does the sort, and we only
     * pull back the top N rows.
     */
    @Query(value = """
            SELECT * FROM search_queries
            WHERE query LIKE :prefix || '%'
            ORDER BY (total_count + (recent_count * :boostFactor)) DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<SearchQuery> findTopByPrefixRecencyAware(@Param("prefix") String prefix,
                                                     @Param("limit") int limit,
                                                     @Param("boostFactor") int boostFactor);

    /**
     * Global trending list (not prefix-scoped) - used for the
     * "Trending Searches" section of the UI.
     */
    @Query(value = """
            SELECT * FROM search_queries
            ORDER BY (total_count + (recent_count * :boostFactor)) DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<SearchQuery> findGlobalTrending(@Param("limit") int limit,
                                           @Param("boostFactor") int boostFactor);

    /**
     * Periodic job: decay recent_count for queries whose last_searched_at
     * has fallen outside the recency window, so that a query which spiked
     * once doesn't stay "trending" forever. This is what keeps trending
     * scores honest over time.
     */
    @Modifying
    @Query(value = """
            UPDATE search_queries
            SET recent_count = 0, updated_at = now()
            WHERE recent_count > 0 AND last_searched_at < :cutoff
            """, nativeQuery = true)
    int decayStaleRecentCounts(@Param("cutoff") LocalDateTime cutoff);
}
