package com.mayezer.streaminghistory.history;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.ratings.*;

import static com.mayezer.streaminghistory.history.HistoryData.*;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({HistoryController.class, RatingController.class})
@Import({SecurityConfiguration.class, HistoryWebTest.Configuration.class})
class HistoryWebTest {
    private static final UUID MOVIE = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID EVENT = UUID.fromString("00000000-0000-0000-0000-000000000002");
    @Autowired MockMvc mvc;

    @Test
    void rendersAllHistoryTemplatesAndEscapesUserTitles() throws Exception {
        for (String path : List.of("/history", "/movies/search", "/movies/new", "/movies/" + MOVIE,
                "/viewings/new?movieId=" + MOVIE, "/viewings/" + EVENT + "/edit", "/viewings/" + EVENT + "/delete")) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().string(containsString("lang=\"pt-BR\"")))
                    .andExpect(content().string(not(containsString("<script>alert"))));
        }
        mvc.perform(get("/movies/" + MOVIE)).andExpect(content().string(containsString("&lt;script&gt;")))
                .andExpect(content().string(containsString("Conclusão desconhecida")));
        mvc.perform(get("/viewings/new").param("movieId", MOVIE.toString()))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("name=\"commandId\"")));
    }

    @Test
    void mutationsRequireCsrfAndValidInputRedirectsWith303() throws Exception {
        mvc.perform(post("/movies").param("title", "Filme")).andExpect(status().isForbidden());
        mvc.perform(post("/viewings").param("movieId", MOVIE.toString())).andExpect(status().isForbidden());
        mvc.perform(post("/viewings/" + EVENT + "/edit")).andExpect(status().isForbidden());
        mvc.perform(post("/viewings/" + EVENT + "/delete")).andExpect(status().isForbidden());
        mvc.perform(post("/movies").with(csrf()).param("title", "Filme").param("year", ""))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/movies/" + MOVIE));
        mvc.perform(post("/viewings").with(csrf()).param("movieId", MOVIE.toString())
                .param("commandId", UUID.randomUUID().toString()).param("observedDate", "2026-12-10")
                .param("timePrecision", "DATE").param("completion", "UNKNOWN"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/movies/" + MOVIE));
    }

    @Test
    void invalidFormsKeepSafeInputAndReturnPortugueseMessages() throws Exception {
        mvc.perform(post("/movies").with(csrf()).param("title", "<script>texto</script>").param("year", "abc"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("Ano:")))
                .andExpect(content().string(containsString("&lt;script&gt;texto&lt;/script&gt;")));
        mvc.perform(post("/viewings").with(csrf()).param("movieId", MOVIE.toString())
                .param("observedDate", "2026-02-30").param("timePrecision", "DATE").param("completion", "UNKNOWN"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("Campos inválidos")));
        mvc.perform(post("/viewings").with(csrf()).param("movieId", MOVIE.toString())
                .param("timePrecision", "INVALID").param("completion", "UNKNOWN"))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(post("/viewings").with(csrf()).param("movieId", "invalid-uuid"))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void malformedFiltersIdsAndUnknownMovieDoNotBecomeServerErrors() throws Exception {
        mvc.perform(get("/history").param("from", "impossível")).andExpect(status().isBadRequest());
        mvc.perform(get("/movies/not-a-uuid")).andExpect(status().isBadRequest());
        mvc.perform(get("/movies/" + UUID.randomUUID())).andExpect(status().isNotFound())
                .andExpect(content().string(containsString("Filme não encontrado")));
    }

    @Test
    void keepsMetadataFiltersInFieldsAndPaginationWithASkipTarget() throws Exception {
        mvc.perform(get("/history").param("genre", "Q123").param("director", "Q456"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"genre\" value=\"Q123\"")))
                .andExpect(content().string(containsString("name=\"director\" value=\"Q456\"")))
                .andExpect(content().string(containsString("genre=Q123&amp;director=Q456")))
                .andExpect(content().string(containsString("class=\"skip-link\" href=\"#conteudo\"")))
                .andExpect(content().string(containsString("<main id=\"conteudo\" tabindex=\"-1\"")));
    }

    @Test
    void ratingFormsShowFourReactionsVersionAndCsrfWithoutNumericEntry() throws Exception {
        mvc.perform(get("/movies/" + MOVIE)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Amei")))
                .andExpect(content().string(not(containsString("inputmode=\"decimal\""))))
                .andExpect(content().string(containsString("value=\"2,5\"")))
                .andExpect(content().string(containsString("value=\"5,0\"")))
                .andExpect(content().string(containsString("value=\"7,5\"")))
                .andExpect(content().string(containsString("value=\"10,0\"")))
                .andExpect(content().string(containsString("aria-pressed=\"true\"")))
                .andExpect(content().string(containsString("name=\"version\" value=\"0\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("Remover avaliação")));
    }

    @Test
    void ratingMutationsRequireCsrfAndRedirectAfterSuccess() throws Exception {
        for (String suffix : List.of("", "/delete")) {
            String path = "/movies/" + MOVIE + "/rating" + suffix;
            mvc.perform(post(path).param("score", "9,5").param("version", "0"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf()).param("score", "9,5").param("version", "0"))
                    .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/movies/" + MOVIE));
        }
    }

    @Test
    void invalidRatingsVersionsAndUnknownMoviesHaveSafeErrors() throws Exception {
        String path = "/movies/" + MOVIE + "/rating";
        mvc.perform(post(path).with(csrf()).param("score", "<script>alert(1)</script>").param("version", "0"))
                .andExpect(status().isUnprocessableContent()).andExpect(content().string(containsString("Avaliação:")))
                .andExpect(content().string(not(containsString("<script>"))));
        mvc.perform(post(path).with(csrf()).param("score", "9,5"))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(post(path).with(csrf()).param("score", "9,5").param("version", "999"))
                .andExpect(status().isConflict());
        mvc.perform(post(path + "/delete").with(csrf()).param("version", "999"))
                .andExpect(status().isConflict());
        mvc.perform(post(path).with(csrf()).param("score", "9,5").param("version", "bad"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/movies/" + UUID.randomUUID() + "/rating").with(csrf())
                .param("score", "9,5").param("version", "0")).andExpect(status().isNotFound());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Configuration {
        @Bean com.mayezer.streaminghistory.catalog.CatalogService catalogService() {
            var repository = new com.mayezer.streaminghistory.catalog.CatalogRepository(null) {
                @Override public Optional<String> externalId(UUID id) { return Optional.empty(); }
            };
            return new com.mayezer.streaminghistory.catalog.CatalogService(null, repository, false);
        }
        @Bean HistoryService historyService() { return new PageService(); }
        @Bean RatingService ratingService() {
            return new RatingService(new RatingRepository(null) {
                @Override public Optional<PersonalRating> find(UUID id, boolean lock) {
                    return MOVIE.equals(id) ? Optional.of(new PersonalRating(id, 95, null, 0)) : Optional.empty();
                }
                @Override public void save(UUID id, int score, long version) {}
                @Override public void delete(UUID id) {}
                @Override public void advanceVersion(UUID id) {}
            });
        }
    }

    static class PageService extends HistoryService {
        PageService() { super(null); }
        @Override public Movie movie(UUID id) {
            if (!MOVIE.equals(id)) throw new HistoryProblem(404, "Filme não encontrado.");
            return new Movie(MOVIE, "<script>alert</script>", null);
        }
        @Override public Summary summary(UUID id) { return new Summary(id, movie(id).title(), null, 1, LocalDate.of(2026, 12, 10), null); }
        @Override public Page<Summary> history(Filter filter) { return new Page<>(List.of(summary(MOVIE)), filter.pageNumber(), 26); }
        @Override public Page<Movie> search(String title, Integer year, int page) { return new Page<>(List.of(movie(MOVIE)), 0, 1); }
        @Override public Page<Viewing> viewings(UUID id, int page) { return new Page<>(List.of(viewing(EVENT)), 0, 1); }
        @Override public Viewing viewing(UUID id) {
            return new Viewing(EVENT, MOVIE, UUID.randomUUID(), LocalDate.of(2026, 12, 10), null, null,
                    null, null, Precision.DATE, null, Completion.UNKNOWN, "MANUAL", 0);
        }
        @Override public UUID createMovie(String title, Integer year) { return MOVIE; }
        @Override public UUID add(ViewingForm form) { HistoryService.validated(EVENT, form); return EVENT; }
    }
}
