package com.mayezer.streaminghistory.history;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;

import com.mayezer.streaminghistory.ratings.PersonalRating;

public final class HistoryData {
    private HistoryData() {}

    public enum Precision {
        DATE("Somente data"), LOCAL_TIME("Data e hora local"), INSTANT("Data, hora e deslocamento UTC"),
        UNKNOWN("Não lembro a data");
        private final String label;
        Precision(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    public enum Completion {
        UNKNOWN("Conclusão desconhecida"), COMPLETED("Concluído"), INCOMPLETE("Não concluído");
        private final String label;
        Completion(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    public record Movie(UUID id, String title, Integer year) {}
    public record Summary(UUID id, String title, Integer year, long total, LocalDate lastDate, Integer scoreTenths) {
        public String ratingLabel() {
            return PersonalRating.label(scoreTenths);
        }
    }
    public record Page<T>(List<T> items, int number, long total) {
        public boolean hasNext() { return ((long) number + 1) * 25 < total; }
    }

    public record Viewing(UUID id, UUID movieId, UUID commandId, LocalDate observedDate,
            LocalTime localTime, Integer utcOffsetMinutes, String zoneId, Instant occurredAt,
            Precision timePrecision, String platform, Completion completion, String origin, long version) {}

    public record ViewingForm(UUID movieId, UUID commandId, Long version,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate observedDate,
            @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime localTime,
            Integer utcOffsetMinutes, String zoneId, Precision timePrecision, String platform,
            Completion completion, Boolean confirmRepeat) {
        public static ViewingForm empty(UUID movieId) {
            return new ViewingForm(movieId, UUID.randomUUID(), 0L, null, null, null, null,
                    Precision.DATE, null, Completion.UNKNOWN, false);
        }
        public static ViewingForm from(Viewing viewing) {
            return new ViewingForm(viewing.movieId(), viewing.commandId(), viewing.version(),
                    viewing.observedDate(), viewing.localTime(), viewing.utcOffsetMinutes(), viewing.zoneId(),
                    viewing.timePrecision(), viewing.platform(), viewing.completion(), false);
        }
    }

    public record Filter(String title,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            String platform, Long minCount, Long maxCount, String sort, Integer page,
            String minRating, String maxRating, Boolean unrated, String genre, String director) {
        public int pageNumber() { return page == null ? 0 : page; }
        public String sortOrder() { return sort == null || sort.isBlank() ? "last" : sort; }
    }
}
