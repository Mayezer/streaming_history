package com.mayezer.streaminghistory.statistics;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;

public final class StatisticsData {
    private StatisticsData() {}

    public record Filter(@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        public boolean bounded() { return from != null || to != null; }
    }
    public record Summary(long films, long viewings, long ratedFilms, BigDecimal averageRating, long undatedViewings) {
        public String averageLabel() {
            return averageRating == null ? "Sem avaliações" : averageRating.setScale(2, RoundingMode.HALF_UP)
                    .toPlainString().replace('.', ',');
        }
    }
    public record Period(int year, long films, long viewings) {}
    public record Genre(String id, String label, long films, long viewings) {}
    public record Report(Summary summary, List<Period> periods, List<Genre> genres, Instant generatedAt) {}
}
