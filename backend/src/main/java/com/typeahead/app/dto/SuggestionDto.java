package com.typeahead.app.dto;

public record SuggestionDto(
        String query,
        long totalCount,
        long recentCount,
        long score
) {}
