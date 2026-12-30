package com.mayezer.streaminghistory.recommendations;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mayezer.streaminghistory.catalog.CatalogData.Snapshot;
import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.CatalogData.Named;
import com.mayezer.streaminghistory.ratings.PersonalRating;

public final class CandidateData {
    private CandidateData() {}
    public record Candidate(Snapshot snapshot, UUID localId, long version, Integer scoreTenths, Integer personalYear) {
        public Candidate(Snapshot snapshot, UUID localId, long version, Integer scoreTenths) {
            this(snapshot, localId, version, scoreTenths, null);
        }
        public Candidate(Snapshot snapshot, UUID localId, long version) { this(snapshot, localId, version, null); }
        public String ratingLabel() { return PersonalRating.label(scoreTenths); }
    }
    public record Feedback(UUID movieId, String title, Integer year, long version, Instant updatedAt) {}
    public record Interest(UUID id, String externalId, double score, Instant createdAt) {}
    public record Refresh(Instant attemptedAt, Instant succeededAt, String errorCode) {}
    public record Selection(List<Candidate> items, Map<RecommendationEligibility, Integer> yearExclusions,
            Map<RecommendationEligibility, Integer> countryExclusions) {
        static Selection select(List<Candidate> candidates) {
            var items = new ArrayList<Candidate>();
            var excluded = new EnumMap<RecommendationEligibility, Integer>(RecommendationEligibility.class);
            var countries = new EnumMap<RecommendationEligibility, Integer>(RecommendationEligibility.class);
            for (var candidate : candidates) {
                var film = candidate.snapshot().film();
                var origin = RecommendationEligibility.country(film.productionCountries());
                if (origin != RecommendationEligibility.ELIGIBLE) {
                    countries.merge(origin, 1, Integer::sum);
                    continue;
                }
                var decision = RecommendationEligibility.assess(film.year(), candidate.personalYear());
                if (decision == RecommendationEligibility.ELIGIBLE) items.add(candidate);
                else excluded.merge(decision, 1, Integer::sum);
            }
            return new Selection(List.copyOf(items), Map.copyOf(excluded), Map.copyOf(countries));
        }
    }
    public record Pool(Selection selection, int total, long unresolved, Refresh refresh, Instant generatedAt) {
        public Pool(List<Candidate> candidates, int total, long unresolved, Refresh refresh, Instant generatedAt) {
            this(Selection.select(candidates), total, unresolved, refresh, generatedAt);
        }
        public List<Candidate> items() { return selection.items(); }
    }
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
            List<ModelContribution> modelContributions, int rawPosition) {
        public Suggestion(Candidate candidate, double score, List<Contribution> contributions,
                List<ModelContribution> modelContributions) {
            this(candidate, score, contributions, modelContributions, 0);
        }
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
    public record Diversity(String version, int moved, int withheld, int maxPerDirector, int types, int withoutTypes) {}
    public record Ranking(Pool pool, List<Suggestion> items, Mode mode, String strategy, ModelStatus modelStatus) {
        public Ranking(Pool pool, List<Suggestion> items, Mode mode, String strategy) {
            this(pool, items, mode, strategy, null);
        }
        public Diversity diversity() {
            var directors = new java.util.HashMap<String, Integer>();
            var types = new java.util.HashSet<String>();
            int moved = 0, missing = 0;
            for (int i = 0; i < Math.min(10, items.size()); i++) {
                var item = items.get(i);
                if (item.rawPosition() > i + 1) moved++;
                var film = item.candidate().snapshot().film();
                if (film.directors() != null) film.directors().stream().map(Named::id).distinct()
                        .forEach(id -> directors.merge(id, 1, Integer::sum));
                var known = PreferencePolicy.CURRENT.genres(film.genres(), true);
                if (known.isEmpty()) missing++;
                known.forEach(t -> types.add(t.id()));
            }
            return new Diversity(PreferencePolicy.CURRENT.diversity(), moved, pool.items().size() - items.size(),
                    directors.values().stream().mapToInt(Integer::intValue).max().orElse(0), types.size(), missing);
        }
    }
}
