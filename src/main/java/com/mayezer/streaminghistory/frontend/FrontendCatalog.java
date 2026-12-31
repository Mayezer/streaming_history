package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.mayezer.streaminghistory.history.HistoryData;

/** Display-only source data plus the explicit identity confirmation form. */
public final class FrontendCatalog {
    private FrontendCatalog() {}
    public record Metadata(String id, String title, String sourceTitle, Integer year, Integer runtimeMinutes,
            String description, List<FrontendRecommendations.Feature> genres, List<FrontendRecommendations.Feature> directors,
            String revision, Instant fetchedAt, Instant expiresAt, boolean stale) {}
    public record Search(String title, Integer year, int number, boolean hasNext, boolean consulted,
            List<Metadata> items, String warning, boolean enabled, HistoryData.Movie target, FrontendMovie.Csrf csrf) {}
    public record Detail(String id, Metadata metadata, UUID localId, HistoryData.Movie target,
            boolean enabled, String warning, FrontendMovie.Csrf csrf) {}
    public record Pool(int total, boolean enabled, boolean running, Instant attemptedAt, Instant succeededAt,
            boolean failed, boolean stale, Instant generatedAt, FrontendMovie.Csrf csrf,
            List<com.mayezer.streaminghistory.catalog.CatalogIngestionRepository.Run> runs,
            com.mayezer.streaminghistory.catalog.CatalogIngestionRepository.Coverage coverage,
            List<com.mayezer.streaminghistory.catalog.CatalogData.Named> genres) {}
    public record Offer(String service, String modality, String addon, String link, Instant expiresAt) {}
    public record Availability(String id, boolean enabled, boolean stale, String warning, boolean known,
            boolean identityKnown, List<Offer> offers, Instant fetchedAt, Instant expiresAt, Instant attemptedAt,
            FrontendMovie.Csrf csrf) {}
}
