package com.mayezer.streaminghistory.history;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.MethodSource;

import static com.mayezer.streaminghistory.history.HistoryData.*;
import static org.assertj.core.api.Assertions.*;

class HistoryServiceTest {
    private static final UUID MOVIE = UUID.randomUUID();

    @Test void unknownDateIsExplicitAndDoesNotAcceptInventedTemporalFields() {
        var form = new ViewingForm(MOVIE, UUID.randomUUID(), 0L, null, null, null, null, Precision.UNKNOWN, null, Completion.UNKNOWN, false);
        var viewing = HistoryService.validated(UUID.randomUUID(), form);
        assertThat(viewing.observedDate()).isNull();
        assertThat(viewing.occurredAt()).isNull();
        assertThat(viewing.timePrecision()).isEqualTo(Precision.UNKNOWN);
        assertThatThrownBy(() -> HistoryService.validated(UUID.randomUUID(),
                new ViewingForm(MOVIE, UUID.randomUUID(), 0L, LocalDate.of(2026, 12, 1), null, null, null,
                        Precision.UNKNOWN, null, Completion.UNKNOWN, false))).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> HistoryService.validated(UUID.randomUUID(),
                new ViewingForm(MOVIE, UUID.randomUUID(), 0L, null, LocalTime.NOON, null, null,
                        Precision.UNKNOWN, null, Completion.UNKNOWN, false))).isInstanceOf(HistoryProblem.class);
    }

    static ViewingForm form(Precision precision, LocalTime time, Integer offset, String zone) {
        return new ViewingForm(MOVIE, UUID.randomUUID(), 0L, LocalDate.of(2026, 12, 10), time,
                offset, zone, precision, "  Plataforma fictícia  ", Completion.UNKNOWN, false);
    }

    @Test
    void preservesDateWithoutInventingTimeAndDoesNotAssumeCompletion() {
        Viewing viewing = HistoryService.validated(UUID.randomUUID(), form(Precision.DATE, null, null, null));
        assertThat(viewing.observedDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(viewing.localTime()).isNull();
        assertThat(viewing.utcOffsetMinutes()).isNull();
        assertThat(viewing.occurredAt()).isNull();
        assertThat(viewing.completion()).isEqualTo(Completion.UNKNOWN);
        assertThat(viewing.platform()).isEqualTo("Plataforma fictícia");
    }

    @Test
    void localTimeDoesNotInferOffsetFromKnownZone() {
        Viewing viewing = HistoryService.validated(UUID.randomUUID(),
                form(Precision.LOCAL_TIME, LocalTime.of(21, 15), null, "America/Sao_Paulo"));
        assertThat(viewing.localTime()).isEqualTo(LocalTime.of(21, 15));
        assertThat(viewing.utcOffsetMinutes()).isNull();
        assertThat(viewing.occurredAt()).isNull();
    }

    @Test
    void knownOffsetComputesInstantWithoutChangingObservedDate() {
        Viewing viewing = HistoryService.validated(UUID.randomUUID(),
                form(Precision.INSTANT, LocalTime.of(23, 30), -180, "America/Sao_Paulo"));
        assertThat(viewing.occurredAt()).isEqualTo(Instant.parse("2026-12-11T02:30:00Z"));
        assertThat(viewing.observedDate()).isEqualTo(LocalDate.of(2026, 12, 10));
    }

    static Stream<ViewingForm> incoherentTimes() {
        return Stream.of(form(Precision.DATE, LocalTime.NOON, null, null),
                form(Precision.DATE, null, 0, null), form(Precision.DATE, null, null, "UTC"),
                form(Precision.LOCAL_TIME, null, null, null), form(Precision.LOCAL_TIME, LocalTime.NOON, 0, null),
                form(Precision.INSTANT, LocalTime.NOON, null, null), form(Precision.INSTANT, LocalTime.NOON, 1081, null),
                form(Precision.INSTANT, LocalTime.NOON, Integer.MAX_VALUE, null),
                form(Precision.INSTANT, LocalTime.NOON, 0, "America/Sao_Paulo"),
                form(Precision.LOCAL_TIME, LocalTime.NOON, null, "Fuso/Inexistente"),
                form(Precision.LOCAL_TIME, LocalTime.of(12, 0, 0, 1), null, null),
                form(null, null, null, null));
    }

    @ParameterizedTest
    @MethodSource("incoherentTimes")
    void rejectsIncoherentPrecisionAndInvalidZones(ViewingForm form) {
        assertThatThrownBy(() -> HistoryService.validated(UUID.randomUUID(), form))
                .isInstanceOfSatisfying(HistoryProblem.class, error -> assertThat(error.status()).isEqualTo(422));
    }

    @Test
    void rejectsMissingDateMovieAndCompletion() {
        for (ViewingForm form : new ViewingForm[]{
                new ViewingForm(null, UUID.randomUUID(), 0L, LocalDate.now(), null, null, null, Precision.DATE, null, Completion.UNKNOWN, false),
                new ViewingForm(MOVIE, UUID.randomUUID(), 0L, null, null, null, null, Precision.DATE, null, Completion.UNKNOWN, false),
                new ViewingForm(MOVIE, UUID.randomUUID(), 0L, LocalDate.now(), null, null, null, Precision.DATE, null, null, false)}) {
            assertThatThrownBy(() -> HistoryService.validated(UUID.randomUUID(), form)).isInstanceOf(HistoryProblem.class);
        }
    }

    @Test
    void rejectsInvalidMovieAndFilterBeforeAccessingDatabase() {
        HistoryService service = new HistoryService(null);
        assertThatThrownBy(() -> service.createMovie("  ", null)).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> service.createMovie("Filme", 10000)).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> service.history(new Filter(null, LocalDate.of(2026, 12, 2),
                LocalDate.of(2026, 12, 1), null, null, null, "last", 0, null, null, null, null, null))).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> service.history(new Filter(null, null, null, null, null, null,
                "title; DROP TABLE movie", 0, null, null, null, null, null))).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> service.history(new Filter(null, null, null, null, 3L, 2L, "last", 0, null, null, null, null, null)))
                .isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> service.search("", null, -1)).isInstanceOf(HistoryProblem.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Q0", "Q01", "q123", "Q1234567890123456", "Q1' OR true--"})
    void rejectsInvalidGenreAndDirectorBeforeAccessingDatabase(String id) {
        for (boolean genre : new boolean[]{true, false}) {
            var filter = new Filter(null, null, null, null, null, null, null, 0, null, null, null,
                    genre ? id : null, genre ? null : id);
            assertThatThrownBy(() -> new HistoryService(null).history(filter))
                    .isInstanceOfSatisfying(HistoryProblem.class, error -> assertThat(error.status()).isEqualTo(400));
        }
    }
}
