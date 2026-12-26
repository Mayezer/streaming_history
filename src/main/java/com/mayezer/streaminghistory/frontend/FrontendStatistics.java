package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import java.util.List;

public record FrontendStatistics(Summary summary, List<Period> periods, List<Genre> genres, Instant generatedAt) {
    public record Summary(long films, long viewings, long ratedFilms, String averageLabel, long undatedViewings) {}
    public record Period(int year, long films, long viewings) {}
    public record Genre(String id, String label, long films, long viewings) {}
}
