package com.mayezer.streaminghistory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

import com.mayezer.streaminghistory.catalog.CatalogRepository;
import com.mayezer.streaminghistory.catalog.CatalogData.*;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.recommendations.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key=",
        "recommender.auto-learning.initial-ms=50", "recommender.auto-learning.poll-ms=100"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AutomaticSchedulingIntegrationTest {
    @Autowired ModelService models;
    @Autowired ModelRepository repository;
    @Autowired CatalogRepository catalog;
    @Autowired HistoryService history;
    @Autowired RatingService ratings;
    @Autowired JdbcTemplate jdbc;
    final List<UUID> movies = new ArrayList<>();
    static final List<String> IDS = List.of("Q997101", "Q997102", "Q997103");

    @AfterEach void cleanup() {
        models.deactivate();
        for (UUID movie : movies) {
            jdbc.update("DELETE FROM personal_rating WHERE movie_id = ?", movie);
            jdbc.update("DELETE FROM movie_external_identity WHERE movie_id = ?", movie);
            jdbc.update("DELETE FROM movie WHERE id = ?", movie);
        }
        for (String id : IDS) jdbc.update("DELETE FROM catalog_metadata WHERE external_id = ?", id);
    }

    String awaitVersionDifferentFrom(String previous) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            var status = models.status();
            if ("ACTIVE".equals(status.state()) && status.version() != null && !status.version().equals(previous)) return status.version();
            Thread.sleep(50);
        }
        throw new AssertionError("O agendamento não atualizou o modelo: " + models.automaticStatus().state());
    }

    @Test void committedRatingsAreLearnedByTheRealSchedulerWithoutCallingTrainingOrActivation() throws Exception {
        Instant now = Instant.parse("2026-12-23T12:00:00Z");
        for (int i = 0; i < IDS.size(); i++) {
            String id = IDS.get(i);
            catalog.save(new Snapshot(new Film(id, "Fictício de agendamento", null, 2026, null, null,
                    List.of(new Named("Q997200", "Gênero fictício")), List.of(new Named("Q" + (997300 + i), "Direção fictícia")), 1, new ProductionCountries(List.of("Q155"), true)),
                    now, now.plusSeconds(86400)));
            UUID movie = catalog.associate(id, null); movies.add(movie);
            ratings.save(movie, Integer.toString(2 + i * 3), 0L);
        }
        models.enableAutomatic();
        String first = awaitVersionDifferentFrom(null);
        assertThat(first).startsWith("ridge-v6-");
        assertThat(models.status().trainingCount()).isEqualTo(3);
        ratings.save(movies.getFirst(), "10", ratings.rating(movies.getFirst()).version());
        String second = awaitVersionDifferentFrom(first);
        assertThat(second).isNotEqualTo(first);
        ratings.delete(movies.getLast(), ratings.rating(movies.getLast()).version());
        awaitVersionDifferentFrom(second);
        assertThat(models.status().trainingCount()).isEqualTo(2);
        models.deactivate();
        Thread.sleep(250);
        assertThat(repository.active()).isEmpty();
    }
}
