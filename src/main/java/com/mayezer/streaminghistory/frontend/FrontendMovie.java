package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import com.mayezer.streaminghistory.history.HistoryData;

/** Explicit display contract: command IDs and mutation versions belong only to forms. */
public record FrontendMovie(HistoryData.Movie movie, long total, LocalDate lastDate,
        String ratingLabel, String ratingScore, List<Event> items, int number, boolean hasNext) {
    public record Event(UUID id, LocalDate observedDate, LocalTime localTime, Integer utcOffsetMinutes,
            String zoneId, Instant occurredAt, String precisionLabel, String platform, String completionLabel,
            String originLabel) {
        static Event from(HistoryData.Viewing event) {
            return new Event(event.id(), event.observedDate(), event.localTime(), event.utcOffsetMinutes(),
                    event.zoneId(), event.occurredAt(), event.timePrecision().getLabel(), event.platform(),
                    event.completion().getLabel(), "IMPORTED".equals(event.origin())
                            ? "Atividade importada e confirmada" : "Registro manual");
        }
    }
    public record Option(String value, String label) {}
    public record Csrf(String headerName, String token) {}
    public record NewMovie(UUID commandId, Csrf csrf) {}
    public record Fields(UUID movieId, UUID commandId, String version, LocalDate observedDate,
            LocalTime localTime, Integer utcOffsetMinutes, String zoneId, HistoryData.Precision timePrecision,
            String platform, HistoryData.Completion completion, boolean confirmRepeat) {
        static Fields from(HistoryData.ViewingForm form) {
            return new Fields(form.movieId(), form.commandId(), form.version().toString(), form.observedDate(),
                    form.localTime(), form.utcOffsetMinutes(), form.zoneId(), form.timePrecision(), form.platform(),
                    form.completion(), Boolean.TRUE.equals(form.confirmRepeat()));
        }
    }
    public record Form(HistoryData.Movie movie, UUID eventId, Fields form,
            List<Option> precisions, List<Option> completions, Csrf csrf) {}
    public record Saved(UUID movieId) {}
}
