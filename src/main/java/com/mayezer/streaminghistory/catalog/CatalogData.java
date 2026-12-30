package com.mayezer.streaminghistory.catalog;

import java.time.Instant;
import java.util.List;

public final class CatalogData {
    private CatalogData() {}
    public record Named(String id, String label) {}
    public record ProductionCountries(List<String> ids, boolean complete) {}
    public record Film(String id, String title, String sourceTitle, Integer year, Integer runtimeMinutes,
            String description, List<Named> genres, List<Named> directors, long revision,
            ProductionCountries productionCountries) {
        public Film(String id, String title, String sourceTitle, Integer year, Integer runtimeMinutes,
                String description, List<Named> genres, List<Named> directors, long revision) {
            this(id, title, sourceTitle, year, runtimeMinutes, description, genres, directors, revision, null);
        }
    }
    public record Snapshot(Film film, Instant fetchedAt, Instant expiresAt) {
        public boolean stale() { return !expiresAt.isAfter(Instant.now()); }
    }
    public record Results(List<Snapshot> items, int page, boolean hasNext, String warning) {}
    public record Detail(Snapshot snapshot, String warning) {}
}
