package com.mayezer.streaminghistory.frontend;

import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.ratings.PersonalRating;
import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.recommendations.CandidateService;
import com.mayezer.streaminghistory.recommendations.RecommendationRatingService;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(FrontendAssessmentController.class)
@Import(SecurityConfiguration.class)
class FrontendAssessmentWebTest {
    @Autowired MockMvc mvc;
    @MockitoBean FrontendAssessmentService forms;
    @MockitoBean RatingService ratings;
    @MockitoBean RecommendationRatingService recommendationRatings;
    @MockitoBean CandidateService candidates;
    static final UUID MOVIE = UUID.randomUUID(), INTEREST = UUID.randomUUID();
    static final String TYPE = "application/x-www-form-urlencoded", EXTERNAL = "Q9998871";
    static final String LOCAL = "/api/frontend/movies/" + MOVIE + "/rating";
    static final String REC = "/api/frontend/recommendations/" + EXTERNAL;

    @Test void formsExposeExactVersionsZeroAndJavaChoicesWithPrivateCsrfWithoutMutations() throws Exception {
        when(forms.rating(eq(MOVIE), any())).thenAnswer(call -> FrontendAssessment.Rating.from(MOVIE, null,
                "Fictício", null, 0, new PersonalRating(MOVIE, 0, null, 9007199254740993L), call.getArgument(1)));
        mvc.perform(get(LOCAL)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value("9007199254740993"))
                .andExpect(jsonPath("$.ratingScore").value("0,0")).andExpect(jsonPath("$.reaction").value("DISLIKE"))
                .andExpect(jsonPath("$.choices[*].label").value(contains("Deslike", "Uma vez só", "Like", "Amei")))
                .andExpect(jsonPath("$.choices[*].score").value(contains("2,5", "5,0", "7,5", "10,0")))
                .andExpect(jsonPath("$.csrf.headerName").value("X-CSRF-TOKEN")).andExpect(jsonPath("$.csrf.token").isString())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-"))));
        verifyNoInteractions(ratings, recommendationRatings, candidates);
    }

    @Test void localRatingAndRemovalDelegateOnlyToRatingServiceWithoutRoundingOrLosingVersion() throws Exception {
        mvc.perform(post(LOCAL).with(csrf()).contentType(TYPE).param("version", "9007199254740993").param("score", "0,0"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.saved").value(true));
        verify(ratings).save(MOVIE, "0,0", 9007199254740993L);
        mvc.perform(post(LOCAL + "/delete").with(csrf()).contentType(TYPE).param("version", "9007199254740994"))
                .andExpect(status().isOk());
        verify(ratings).delete(MOVIE, 9007199254740994L);
        verifyNoInteractions(recommendationRatings, candidates);
    }

    @Test void recommendationRatingKeepsOptionalUnknownDateAndExplicitDate() throws Exception {
        mvc.perform(post(REC + "/rating").with(csrf()).contentType(TYPE).param("score", "5,0").param("version", "0"))
                .andExpect(status().isOk());
        verify(recommendationRatings).save(EXTERNAL, "5,0", 0L, null);
        mvc.perform(post(REC + "/rating").with(csrf()).contentType(TYPE).param("score", "7,5").param("version", "1")
                .param("date", "2026-12-01")).andExpect(status().isOk());
        verify(recommendationRatings).save(EXTERNAL, "7,5", 1L, LocalDate.of(2026, 12, 1));
        verifyNoInteractions(ratings, candidates);
    }

    @Test void preferenceMutationsKeepStrategyRewatchInterestIdentityAndSharedVersion() throws Exception {
        mvc.perform(post(REC + "/interest").with(csrf()).contentType(TYPE).param("strategy", "content-v1").param("rewatch", "true"))
                .andExpect(status().isOk());
        verify(candidates).markInterest(EXTERNAL, "content-v1", true);
        mvc.perform(post(REC + "/interest/delete").with(csrf()).contentType(TYPE)
                .param("strategy", "content-v1").param("interestId", INTEREST.toString())).andExpect(status().isOk());
        verify(candidates).undoInterest(EXTERNAL, "content-v1", INTEREST);
        mvc.perform(post(REC + "/feedback").with(csrf()).contentType(TYPE).param("version", "9007199254740993"))
                .andExpect(status().isOk());
        verify(candidates).dismiss(EXTERNAL, 9007199254740993L);
        mvc.perform(post("/api/frontend/movies/" + MOVIE + "/feedback/delete").with(csrf()).contentType(TYPE).param("version", "9"))
                .andExpect(status().isOk());
        verify(candidates).undoFeedback(MOVIE, 9L);
        verifyNoInteractions(ratings, recommendationRatings);
    }

    @Test void invalidBindingNeverReachesMutationServices() throws Exception {
        mvc.perform(post(REC + "/rating").with(csrf()).contentType(TYPE).param("score", "5,0")
                .param("version", "0").param("date", "2026-02-30")).andExpect(status().isBadRequest());
        mvc.perform(post(LOCAL).with(csrf()).contentType(TYPE).param("score", "5").param("version", "1.5"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(REC + "/interest/delete").with(csrf()).contentType(TYPE)
                .param("strategy", "content-v1").param("interestId", "invalid")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/frontend/recommendations/feedback?page=1.5")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/frontend/movies/not-a-uuid/rating")).andExpect(status().isBadRequest());
        verifyNoInteractions(forms, ratings, recommendationRatings, candidates);
    }

    @Test void everyMutationRequiresCsrfLocalHostAndOrigin() throws Exception {
        for (String path : new String[]{LOCAL, LOCAL + "/delete", REC + "/rating", REC + "/interest",
                REC + "/interest/delete", REC + "/feedback", "/api/frontend/movies/" + MOVIE + "/feedback/delete"}) {
            mvc.perform(post(path).contentType(TYPE)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf().useInvalidToken()).contentType(TYPE)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf()).header("Origin", "https://example.com").contentType(TYPE)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf()).contentType(TYPE).with(request -> { request.setServerName("example.com"); return request; }))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(forms, ratings, recommendationRatings, candidates);
    }

    @Test void domainConflictsAndUnknownFailuresHaveSafeJsonAndNeverSucceedOptimistically() throws Exception {
        doThrow(new HistoryProblem(409, "A avaliação foi alterada. Recarregue.")).when(ratings).save(MOVIE, "5,0", 0L);
        mvc.perform(post(LOCAL).with(csrf()).contentType(TYPE).param("score", "5,0").param("version", "0"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(containsString("Recarregue")));
        when(forms.feedback(eq(0), any())).thenThrow(new DataAccessResourceFailureException("secret /private/path"));
        mvc.perform(get("/api/frontend/recommendations/feedback")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.reference").isString()).andExpect(content().string(not(containsString("secret"))));
        when(forms.preferences(eq(EXTERNAL), eq(false), any())).thenThrow(new IllegalStateException("private-stack"));
        mvc.perform(get(REC + "/preferences")).andExpect(status().isInternalServerError())
                .andExpect(content().string(not(containsString("private-stack"))));
    }
}
