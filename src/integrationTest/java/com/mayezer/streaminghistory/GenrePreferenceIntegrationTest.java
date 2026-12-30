package com.mayezer.streaminghistory;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import com.mayezer.streaminghistory.catalog.CatalogData.*;
import com.mayezer.streaminghistory.catalog.CatalogRepository;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.recommendations.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {"spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key="})
@Transactional
class GenrePreferenceIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired GenrePreferenceService preferences;
    @Autowired CandidateService candidates;
    @Autowired CatalogRepository catalog;

    @BeforeEach void isolate() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        jdbc.execute("TRUNCATE movie, catalog_metadata, candidate_pool, recommendation_model CASCADE");
        jdbc.update("UPDATE recommendation_learning SET enabled = false");
        jdbc.update("UPDATE recommendation_preference SET profile = ?::jsonb, revision = 0",
                tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(GenreProfile.INITIAL));
    }

    void candidate(String id, String genre) {
        var now = Instant.now();
        catalog.save(new Snapshot(new Film(id, "Fictional " + id, null, 2000, null, null,
                List.of(new Named(genre, genre)), List.of(), 1, new ProductionCountries(List.of("Q155"), true)), now, now.plusSeconds(86400)));
        jdbc.update("INSERT INTO candidate_pool(provider, external_id) VALUES ('WIKIDATA', ?)", id);
    }

    @Test void defaultsPersistAndEditsAreAtomicVersionedAndIndependentOfRatingsHistoryAndConsent() {
        var initial = preferences.state();
        assertThat(initial.profile()).isEqualTo(GenreProfile.INITIAL);
        assertThat(initial.options()).hasSize(6);
        preferences.save(List.of("Q471839", "Q157443"), initial.revision());
        assertThat(new GenrePreferenceService(jdbc).profile().genres()).containsExactly("Q157443", "Q471839");
        assertThat(preferences.state().revision()).isEqualTo(initial.revision() + 1);
        assertThatThrownBy(() -> preferences.save(List.of(), initial.revision())).isInstanceOfSatisfying(HistoryProblem.class,
                problem -> assertThat(problem.status()).isEqualTo(409));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM personal_rating", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT enabled FROM recommendation_learning WHERE singleton", Boolean.class)).isFalse();
    }

    @Test void choosingAndClearingGenresImmediatelyReordersTheEligiblePoolWithoutFetchingOrExcludingOtherGenres() {
        candidate("Q9900041", "Q188473"); candidate("Q9900042", "Q157443"); candidate("Q9900043", "Q130232");
        assertThat(candidates.recommendations().items().getFirst().candidate().snapshot().film().id()).isEqualTo("Q9900041");
        preferences.save(List.of("Q157443"), 0L);
        var ranked = candidates.recommendations();
        assertThat(ranked.strategy()).isEqualTo("content-v3");
        assertThat(ranked.items()).hasSize(3);
        assertThat(ranked.items().getFirst().candidate().snapshot().film().id()).isEqualTo("Q9900042");
        assertThat(ranked.items().getFirst().contributions()).isEmpty();
        assertThat(candidates.comparison().strategies()).extracting(RecommendationComparison.Strategy::version)
                .contains("declared-genres-v1", "general-id-v1");
        preferences.save(List.of("Q130232"), 1L);
        assertThat(candidates.recommendations().items().getFirst().candidate().snapshot().film().id()).isEqualTo("Q9900043");
        preferences.save(List.of(), 2L);
        assertThat(preferences.profile()).isEqualTo(GenreProfile.EMPTY);
        assertThat(candidates.recommendations().items()).allSatisfy(s -> assertThat(s.score()).isZero());
        assertThat(candidates.recommendations().mode()).isEqualTo(CandidateData.Mode.GENERAL);
    }

    @Test void unknownDuplicatedAndNonGenreIdsCannotBeSaved() {
        for (var genres : List.of(List.of("Q99999999"), List.of("Q157443", "Q157443"), List.of("Q2678111")))
            assertThatThrownBy(() -> preferences.save(genres, 0L)).isInstanceOfSatisfying(HistoryProblem.class,
                    problem -> assertThat(problem.status()).isEqualTo(422));
        assertThat(preferences.state().revision()).isZero();
    }
}
