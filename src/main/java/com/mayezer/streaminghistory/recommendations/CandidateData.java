package com.mayezer.streaminghistory.recommendations;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.mayezer.streaminghistory.catalog.CatalogData.Snapshot;
import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.CatalogData.Named;
import com.mayezer.streaminghistory.ratings.PersonalRating;

public final class CandidateData {
    private CandidateData() {}
    public record Candidate(Snapshot snapshot, UUID localId, long version, Integer scoreTenths) {
        public Candidate(Snapshot snapshot, UUID localId, long version) { this(snapshot, localId, version, null); }
        public String ratingLabel() { return PersonalRating.label(scoreTenths); }
    }
    public record Feedback(UUID movieId, String title, Integer year, long version, Instant updatedAt) {}
    public record Interest(UUID id, String externalId, double score, Instant createdAt) {}
    public record Refresh(Instant attemptedAt, Instant succeededAt, String errorCode) {}
    public record Pool(List<Candidate> items, int total, long unresolved, Refresh refresh, Instant generatedAt) {}
    public record Evidence(UUID movieId, Film film, Integer scoreTenths, List<LocalDate> dates) {}
    public record Contribution(String block, Named feature, UUID movieId, String title, Integer scoreTenths,
            int viewings, double signal, double repetition, double recency, double value) {
        public String ratingLabel() { return PersonalRating.label(scoreTenths); }
    }
    public record ModelContribution(String block, Named feature, double value) {}
    public record ModelMetrics(int count, double mae, double meanMae) {}
    public record AutomaticStatus(boolean enabled, String state, String message, String version, Instant updatedAt) {}
    public record ModelStatus(String state, String message, String version, Instant activatedAt,
            Double intercept, int trainingCount, ModelMetrics validation, ModelMetrics test) {}
    public record Suggestion(Candidate candidate, double score, List<Contribution> contributions,
            List<ModelContribution> modelContributions) {
        public Suggestion(Candidate candidate, double score, List<Contribution> contributions) {
            this(candidate, score, contributions, List.of());
        }
        public List<Contribution> reasons() {
            if (score <= 0) return List.of();
            return contributions.stream().filter(c -> c.value() > 0)
                    .sorted(java.util.Comparator.comparingDouble(Contribution::value).reversed()
                            .thenComparing(Contribution::block).thenComparing(c -> c.feature().id())
                            .thenComparing(Contribution::movieId))
                    .limit(3).toList();
        }
    }
    public enum Mode { PERSONALIZED, GENERAL, INSUFFICIENT, EMPTY, TRAINED }
    public record Ranking(Pool pool, List<Suggestion> items, Mode mode, String strategy, ModelStatus modelStatus) {
        public Ranking(Pool pool, List<Suggestion> items, Mode mode, String strategy) {
            this(pool, items, mode, strategy, null);
        }
    }
}
