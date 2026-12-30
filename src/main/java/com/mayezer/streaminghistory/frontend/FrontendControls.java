package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import com.mayezer.streaminghistory.recommendations.CandidateData.Diversity;
import java.util.List;
import java.util.Map;

/** Screen contracts deliberately omit datasets, model weights and restoration bytes. */
public final class FrontendControls {
    private FrontendControls() {}
    public record Metric(int count, double mae, double meanMae) {}
    public record Model(String state, String message, String version, Instant activatedAt, int trainingCount,
            Metric validation, Metric test, boolean inUse) {}
    public record Learning(boolean enabled, String state, String message, String version, Instant updatedAt) {}
    public record ModelForm(Model model, Learning learning, com.mayezer.streaminghistory.recommendations.GenrePreferenceService.State preferences, Instant generatedAt, FrontendMovie.Csrf csrf) {}
    public record Coverage(int personalMovies, long rated, long zeroRatings, long unratedViewed,
            long ratedWithoutIdentity, long ratedWithoutMetadata, long ratedWithoutFeatures,
            long missingGenres, long missingTypes, long missingDirectors, long staleMetadata, int eligibleLabels,
            int poolMovies, long eligibleCandidates, Map<Integer, Long> ratingDistribution) {}
    public record Training(Coverage coverage, long excludedCountries, long pendingCountries, int retainedFilms,
            long unresolvedImports, int trainCount, int validationCount,
            int testCount, List<String> blockers, String protocol, List<String> limitations,
            Instant generatedAt, FrontendMovie.Csrf csrf) {}
    public record Comparison(String activeStrategy, Model model, FrontendRecommendations.Pool pool, List<Strategy> strategies) {}
    public record Strategy(String label, String version, String mode, List<Item> items, long sharedWithContent,
            int genres, int directors, int withoutGenres, int withoutDirectors, Diversity diversity) {}
    public record Item(String id, String title, Integer year, double score, int rawPosition, String revision,
            Instant fetchedAt, Instant expiresAt, boolean stale) {}
    public record Saved(boolean saved) {}
}
