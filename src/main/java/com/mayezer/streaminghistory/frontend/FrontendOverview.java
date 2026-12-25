package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record FrontendOverview(Metrics summary, List<RecentMovie> recent, Instant generatedAt) {
    public record Metrics(long films, long viewings, long ratedFilms, String averageLabel, long undatedViewings) {}
    public record RecentMovie(UUID id, String title, Integer year, long viewings, LocalDate lastDate, String ratingLabel) {}
}
