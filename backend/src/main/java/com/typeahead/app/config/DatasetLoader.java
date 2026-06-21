package com.typeahead.app.config;

import com.opencsv.CSVReader;
import com.typeahead.app.model.SearchQuery;
import com.typeahead.app.repository.SearchQueryRepository;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * One-time bulk loader for the seed dataset (queries_seed.csv, produced by
 * data-pipeline/process_dataset.py from the AOL search log).
 *
 * Runs on startup ONLY if the search_queries table is empty, so restarting
 * the backend doesn't re-import or duplicate data. Uses JDBC batch inserts
 * (saveAll in chunks) rather than one INSERT per row for reasonable load
 * time on 100k+ rows.
 */
@Slf4j
@Component
public class DatasetLoader {

    private final SearchQueryRepository repository;

    @Value("${typeahead.dataset.seed-file:./data/queries_seed.csv}")
    private String seedFilePath;

    private static final DateTimeFormatter TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int BATCH_SIZE = 2000;

    public DatasetLoader(SearchQueryRepository repository) {
        this.repository = repository;
    }

    @PostConstruct
    public void loadIfEmpty() {
        long existingCount = repository.count();
        if (existingCount > 0) {
            log.info("search_queries already has {} rows - skipping dataset load", existingCount);
            return;
        }

        if (!Files.exists(Paths.get(seedFilePath))) {
            log.warn("Seed file not found at {} - skipping dataset load. " +
                    "Run data-pipeline/process_dataset.py first.", seedFilePath);
            return;
        }

        log.info("search_queries table is empty - loading seed dataset from {}", seedFilePath);
        long start = System.currentTimeMillis();
        int total = 0;

        try (CSVReader reader = new CSVReader(new InputStreamReader(
                Files.newInputStream(Paths.get(seedFilePath)), StandardCharsets.UTF_8))) {
            String[] header = reader.readNext(); // skip header
            String[] row;
            List<SearchQuery> batch = new ArrayList<>(BATCH_SIZE);

            while ((row = reader.readNext()) != null) {
                if (row.length < 4) continue;

                String query = row[0];
                long totalCount = parseLongSafe(row[1]);
                long recentCount = parseLongSafe(row[2]);
                LocalDateTime lastSearchedAt;
                try {
                    lastSearchedAt = LocalDateTime.parse(row[3], TS_FORMAT);
                } catch (Exception e) {
                    lastSearchedAt = LocalDateTime.now();
                }

                LocalDateTime now = LocalDateTime.now();
                batch.add(SearchQuery.builder()
                        .query(query)
                        .totalCount(totalCount)
                        .recentCount(recentCount)
                        .lastSearchedAt(lastSearchedAt)
                        .createdAt(now)
                        .updatedAt(now)
                        .build());

                if (batch.size() >= BATCH_SIZE) {
                    repository.saveAll(batch);
                    total += batch.size();
                    batch.clear();
                }
            }

            if (!batch.isEmpty()) {
                repository.saveAll(batch);
                total += batch.size();
            }

        } catch (IOException e) {
            log.error("Failed to load seed dataset: {}", e.getMessage(), e);
            return;
        } catch (Exception e) {
            log.error("Unexpected error loading seed dataset: {}", e.getMessage(), e);
            return;
        }

        long elapsedMs = System.currentTimeMillis() - start;
        log.info("Dataset load complete: {} rows inserted in {} ms", total, elapsedMs);
    }

    private long parseLongSafe(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 0L;
        }
    }
}
