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
    public record Candidate(Snapshot snapshot, UUID localId, long version) {}
    public record Feedback(UUID movieId, String title, Integer year, long version, Instant updatedAt) {}
    public record Refresh(Instant attemptedAt, Instant succeededAt, String errorCode) {}
    public record Pool(List<Candidate> items, int total, long unresolved, Refresh refresh, Instant generatedAt) {}
    public record Evidence(UUID movieId, Film film, Integer scoreTenths, List<LocalDate> dates) {}
    public record Contribution(String block, Named feature, UUID movieId, String title, Integer scoreTenths,
            int viewings, double signal, double repetition, double recency, double value) {
        public String ratingLabel() { return PersonalRating.label(scoreTenths); }
    }
    public record Suggestion(Candidate candidate, double score, List<Contribution> contributions) {
        public List<Contribution> reasons() {
            if (score <= 0) return List.of();
            return contributions.stream().filter(c -> c.value() > 0)
                    .sorted(java.util.Comparator.comparingDouble(Contribution::value).reversed()
                            .thenComparing(Contribution::block).thenComparing(c -> c.feature().id())
                            .thenComparing(Contribution::movieId))
                    .limit(3).toList();
        }
    }
    public enum Mode { PERSONALIZED, GENERAL, INSUFFICIENT, EMPTY }
    public record Ranking(Pool pool, List<Suggestion> items, Mode mode, String strategy) {}
}
