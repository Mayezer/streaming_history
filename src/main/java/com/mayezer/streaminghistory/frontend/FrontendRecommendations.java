package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mayezer.streaminghistory.recommendations.CandidateData;
import com.mayezer.streaminghistory.recommendations.RecommendationEligibility;

public record FrontendRecommendations(boolean rewatch, String mode, String strategy, Model model,
        Learning learning, Pool pool, CandidateData.Diversity diversity, List<Item> items, int number, int total, boolean hasNext,
        int interestCount, boolean catalogEnabled, boolean refreshRunning) {
    public record Filter(Integer page) { public int pageNumber() { return page == null ? 0 : page; } }
    public record Model(String state, String message, String version, Instant activatedAt, Double intercept, boolean inUse) {}
    public record Learning(boolean enabled, String state, String message, Instant updatedAt) {}
    public record Refresh(Instant attemptedAt, Instant succeededAt, boolean failed) {}
    public record Pool(int total, int eligible, long unresolved, Refresh refresh, boolean stale, Instant generatedAt,
            int minimumYear, Map<RecommendationEligibility, Integer> yearExclusions,
            Map<RecommendationEligibility, Integer> countryExclusions) {
        static Pool from(CandidateData.Pool pool) {
            var refresh = pool.refresh();
            var state = refresh == null ? null : new Refresh(refresh.attemptedAt(), refresh.succeededAt(), refresh.errorCode() != null);
            boolean stale = refresh != null && refresh.succeededAt() != null
                    && !refresh.succeededAt().plusSeconds(86400).isAfter(pool.generatedAt());
            return new Pool(pool.total(), pool.items().size(), pool.unresolved(), state, stale, pool.generatedAt(),
                    RecommendationEligibility.MIN_YEAR, pool.selection().yearExclusions(), pool.selection().countryExclusions());
        }
    }
    public record Feature(String id, String label) {}
    public record Reason(String block, Feature feature, UUID movieId, String title, String ratingLabel,
            boolean rated, int viewings, double value) {}
    public record Block(String name, double value) {}
    public record ModelReason(String block, Feature feature, double value) {}
    public record Metadata(String sourceTitle, Integer year, Integer runtimeMinutes, String description,
            List<Feature> genres, List<Feature> directors, long revision, Instant fetchedAt, Instant expiresAt, boolean stale) {}
    public record Offer(String service, String modality, String addon) {}
    public record Availability(boolean enabled, boolean stale, String warning, boolean known, boolean identityKnown,
            List<Offer> offers, Instant fetchedAt, Instant expiresAt, Instant attemptedAt) {}
    public record Item(String id, UUID localId, String title, String ratingLabel, double score, int rawPosition,
            List<Block> totals, List<Reason> reasons, List<ModelReason> modelReasons, boolean interested, Metadata metadata, Availability availability) {}
}
