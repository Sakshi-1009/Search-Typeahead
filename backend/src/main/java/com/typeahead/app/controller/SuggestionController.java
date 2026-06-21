package com.typeahead.app.controller;

import com.typeahead.app.dto.SuggestionDto;
import com.typeahead.app.service.SuggestionService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
public class SuggestionController {

    private final SuggestionService suggestionService;

    public SuggestionController(SuggestionService suggestionService) {
        this.suggestionService = suggestionService;
    }

    /**
     * GET /suggest?q=<prefix>&recency=true|false
     *
     * recency defaults to false (basic, all-time popularity ranking - the
     * 60% baseline requirement). Pass recency=true to get the bonus
     * recency-aware ranking so both behaviors are demonstrable from the
     * same endpoint, as the assignment requires.
     */
    @GetMapping("/suggest")
    public Map<String, Object> suggest(
            @RequestParam(name = "q", required = false, defaultValue = "") String q,
            @RequestParam(name = "recency", required = false, defaultValue = "false") boolean recency) {

        List<SuggestionDto> suggestions = suggestionService.getSuggestions(q, recency);
        return Map.of(
                "query", q,
                "recencyAware", recency,
                "count", suggestions.size(),
                "suggestions", suggestions
        );
    }

    @GetMapping("/trending")
    public Map<String, Object> trending(
            @RequestParam(name = "limit", required = false, defaultValue = "10") int limit) {
        List<SuggestionDto> trending = suggestionService.getTrending(Math.min(limit, 50));
        return Map.of("count", trending.size(), "trending", trending);
    }

    @GetMapping("/stats/cache")
    public SuggestionService.CacheStats cacheStats() {
        return suggestionService.getCacheStats();
    }
}
