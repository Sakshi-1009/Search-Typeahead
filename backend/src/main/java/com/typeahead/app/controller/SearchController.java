package com.typeahead.app.controller;

import com.typeahead.app.service.BatchWriteService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
public class SearchController {

    private final BatchWriteService batchWriteService;

    public SearchController(BatchWriteService batchWriteService) {
        this.batchWriteService = batchWriteService;
    }

    public record SearchRequest(@NotBlank(message = "query must not be blank") String query) {}

    /**
     * POST /search
     * Body: { "query": "iphone" }
     *
     * Returns the dummy "Searched" response immediately. The actual
     * count update is buffered (see BatchWriteService) and NOT written
     * to Postgres synchronously - this is what keeps this endpoint fast
     * under load and is the core of the batch-write requirement.
     *
     * @Valid enforces @NotBlank on SearchRequest.query - a blank/missing
     * query returns 400 via GlobalExceptionHandler rather than silently
     * succeeding, since "search submitted" should mean an actual query
     * was recorded.
     */
    @PostMapping("/search")
    public Map<String, String> search(@Valid @RequestBody SearchRequest request) {
        String query = request.query().trim().toLowerCase();
        batchWriteService.recordSearch(query);
        return Map.of("message", "Searched");
    }

    @GetMapping("/stats/batch")
    public BatchWriteService.BatchStats batchStats() {
        return batchWriteService.getStats();
    }
}
