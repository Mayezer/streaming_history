package com.mayezer.streaminghistory;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.catalog.CatalogRepository;
import com.mayezer.streaminghistory.catalog.CatalogData.*;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.history.HistoryData.Completion;
import com.mayezer.streaminghistory.history.HistoryData.Precision;
import com.mayezer.streaminghistory.history.HistoryData.ViewingForm;
import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.statistics.StatisticsService;
import com.mayezer.streaminghistory.statistics.StatisticsData.*;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key="})
@AutoConfigureMockMvc
@Transactional
class StatisticsIntegrationTest {
    @Autowired StatisticsService service;
    @Autowired HistoryService history;
    @Autowired RatingService ratings;
    @Autowired CatalogRepository catalog;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    @BeforeEach void isolateFixture() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        jdbc.execute("TRUNCATE movie CASCADE");
    }
    UUID movie(Integer tenths) {
        UUID id = history.createMovie("Homônimo fictício", 2026);
        if (tenths != null) ratings.save(id, com.mayezer.streaminghistory.ratings.PersonalRating.format(tenths), 0L);
        return id;
    }
    UUID viewing(UUID movie, String date) {
        return history.add(new ViewingForm(movie, UUID.randomUUID(), 0L, date == null ? null : LocalDate.parse(date),
                null, null, null, date == null ? Precision.UNKNOWN : Precision.DATE, null, Completion.UNKNOWN, true));
    }
    void metadata(UUID movie, String id, List<Named> genres) {
        Instant old = Instant.parse("2025-01-01T00:00:00Z");
        catalog.save(new Snapshot(new Film(id, "Filme fictício", null, 2026, null, null, genres, List.of(), 1), old, old.plusSeconds(86400)));
        catalog.associate(id, movie);
    }
    Filter all() { return new Filter(null, null); }
    Filter dates(String from, String to) { return new Filter(from == null ? null : LocalDate.parse(from), to == null ? null : LocalDate.parse(to)); }

    @Test void emptyAndRatedOnlyMoviesDoNotBecomeConsumptionOrZeroAverage() {
        movie(100);
        var report = service.report(all());
        assertThat(report.summary()).isEqualTo(new Summary(0, 0, 0, null, 0));
        assertThat(report.summary().averageLabel()).isEqualTo("Sem avaliações");
        assertThat(report.periods()).isEmpty();
        assertThat(report.genres()).isEmpty();
    }

    @Test void countsSessionsAndHomonymsButRatesEachViewedMovieOnlyOnceIncludingZero() {
        UUID first = movie(0), second = movie(100), unrated = movie(null);
        movie(25);
        viewing(first, "2025-12-31"); viewing(first, "2026-01-01"); viewing(first, null);
        viewing(second, "2026-01-02"); viewing(unrated, null);
        var report = service.report(all());
        assertThat(report.summary().films()).isEqualTo(3);
        assertThat(report.summary().viewings()).isEqualTo(5);
        assertThat(report.summary().ratedFilms()).isEqualTo(2);
        assertThat(report.summary().averageRating()).isEqualByComparingTo("5");
        assertThat(report.summary().undatedViewings()).isEqualTo(2);
        assertThat(report.periods()).containsExactly(new Period(2026, 2, 2), new Period(2025, 1, 1));
        assertThat(report.genres()).containsExactly(new Genre(null, null, 3, 5));
    }

    @Test void periodLimitsAreInclusiveAndUnknownDatesAreExplicitlyOutsideFilteredTotals() {
        UUID first = movie(0), second = movie(100);
        viewing(first, "2025-12-31"); viewing(first, "2026-01-01"); viewing(first, null);
        viewing(second, "2026-01-02"); viewing(second, "2026-01-03");
        var report = service.report(dates("2026-01-01", "2026-01-02"));
        assertThat(report.summary().films()).isEqualTo(2);
        assertThat(report.summary().viewings()).isEqualTo(2);
        assertThat(report.summary().averageRating()).isEqualByComparingTo("5");
        assertThat(report.summary().undatedViewings()).isOne();
        assertThat(report.periods()).containsExactly(new Period(2026, 2, 2));
        assertThat(service.report(dates("2026-01-01", "2026-01-01")).summary().averageLabel()).isEqualTo("0,00");
        assertThat(service.report(dates("2026-01-02", null)).summary().viewings()).isEqualTo(2);
        assertThat(service.report(dates(null, "2025-12-31")).summary().viewings()).isOne();
        assertThat(service.report(dates("2027-01-01", null)).summary().films()).isZero();
    }

    @Test void genresUseIdentityDeduplicateFeaturesAndRetainOldAndUnknownMetadata() {
        UUID first = movie(null), second = movie(null), unknown = movie(null), empty = movie(null);
        viewing(first, "2026-01-01"); viewing(first, "2026-01-01");
        viewing(second, "2026-01-02"); viewing(unknown, null); viewing(empty, "2026-01-03");
        metadata(first, "Q9897701", List.of(new Named("Q123", "Mesmo nome"), new Named("Q123", "Mesmo nome"), new Named("Q124", "Mesmo nome")));
        metadata(second, "Q9897702", List.of(new Named("Q123", "Mesmo nome")));
        metadata(empty, "Q9897703", List.of());
        var report = service.report(all());
        assertThat(report.summary().films()).isEqualTo(4);
        assertThat(report.summary().viewings()).isEqualTo(5);
        assertThat(report.genres()).containsExactly(new Genre("Q123", "Mesmo nome", 2, 3),
                new Genre("Q124", "Mesmo nome", 1, 2), new Genre(null, null, 2, 2));
        assertThat(report.genres().stream().mapToLong(Genre::viewings).sum()).isEqualTo(7);
    }

    @Test void ratingAndViewingEditsAppearOnTheNextReadWithoutChangingPersonalData() {
        UUID id = movie(0);
        UUID event = viewing(id, "2026-01-01");
        ratings.save(id, "10", ratings.rating(id).version());
        assertThat(service.report(all()).summary().averageLabel()).isEqualTo("10,00");
        var stored = history.viewing(event);
        history.edit(event, new ViewingForm(id, stored.commandId(), stored.version(), LocalDate.of(2025, 12, 31),
                null, null, null, Precision.DATE, null, Completion.INCOMPLETE, true));
        assertThat(service.report(dates("2026-01-01", null)).summary().viewings()).isZero();
        assertThat(service.report(all()).periods()).containsExactly(new Period(2025, 1, 1));
        history.delete(event, history.viewing(event).version(), true);
        assertThat(service.report(all()).summary().films()).isZero();
        assertThat(ratings.rating(id).scoreTenths()).isEqualTo(100);
    }

    @Test void fullJsonFlowUsesTheDatabaseWithoutMutationsAndRejectsInvalidIntervals() throws Exception {
        UUID id = movie(75); viewing(id, "2026-01-01");
        var before = jdbc.queryForList("SELECT * FROM viewing_event");
        mvc.perform(get("/api/frontend/statistics").param("from", "2026-01-01").param("to", "2026-01-01"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("7,50")))
                .andExpect(jsonPath("$.genres[0].id").isEmpty())
                .andExpect(jsonPath("$.genres[0].films").value(1));
        mvc.perform(get("/")).andExpect(status().isFound()).andExpect(redirectedUrl("/app/"));
        mvc.perform(get("/api/frontend/statistics").param("from", "2026-02-01").param("to", "2026-01-01"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/frontend/statistics").param("to", "+10000-01-01")).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForList("SELECT * FROM viewing_event")).isEqualTo(before);
        assertThat(ratings.rating(id).scoreTenths()).isEqualTo(75);
    }
}
