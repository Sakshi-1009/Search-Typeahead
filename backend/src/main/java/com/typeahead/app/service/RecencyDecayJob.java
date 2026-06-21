package com.typeahead.app.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * Periodically resets recent_count to 0 for any query whose last_searched_at
 * has fallen outside the recency window (default 7 days).
 *
 * This is what prevents a query that was popular only briefly from
 * permanently dominating the recency-aware ranking - without this decay,
 * a query searched 1000 times in one afternoon a year ago would still
 * out-rank a query getting steady moderate traffic today.
 *
 * Trade-off: this is a coarse "cliff" decay (count drops to 0 the moment
 * it exits the window) rather than smooth exponential decay, which is
 * simpler to implement, explain, and reason about for this assignment's
 * scope, at the cost of a sudden rather than gradual ranking drop.
 */
@Slf4j
@Service
public class RecencyDecayJob {

    private final com.typeahead.app.repository.SearchQueryRepository repository;

    @Value("${typeahead.trending.recency-window-days}")
    private int recencyWindowDays;

    public RecencyDecayJob(com.typeahead.app.repository.SearchQueryRepository repository) {
        this.repository = repository;
    }

    // Runs every 10 minutes - frequent enough that the window boundary is
    // respected reasonably closely, infrequent enough to be cheap.
    @Scheduled(fixedRate = 600_000)
    @Transactional
    public void decayStaleRecentCounts() {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(recencyWindowDays);
        int updated = repository.decayStaleRecentCounts(cutoff);
        if (updated > 0) {
            log.info("Recency decay job: reset recent_count for {} queries older than {}", updated, cutoff);
        }
    }
}
