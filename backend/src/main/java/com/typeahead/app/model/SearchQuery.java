package com.typeahead.app.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "search_queries")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SearchQuery {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "search_queries_seq")
    @SequenceGenerator(name = "search_queries_seq", sequenceName = "search_queries_id_seq", allocationSize = 500)
    private Long id;

    @Column(name = "query", nullable = false, unique = true)
    private String query;

    @Column(name = "total_count", nullable = false)
    private Long totalCount;

    @Column(name = "recent_count", nullable = false)
    private Long recentCount;

    @Column(name = "last_searched_at", nullable = false)
    private LocalDateTime lastSearchedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
