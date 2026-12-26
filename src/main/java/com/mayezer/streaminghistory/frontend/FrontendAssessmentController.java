package com.mayezer.streaminghistory.frontend;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.recommendations.CandidateService;
import com.mayezer.streaminghistory.recommendations.RecommendationRatingService;

@RestController
@RequestMapping("/api/frontend")
public class FrontendAssessmentController {
    private final FrontendAssessmentService forms;
    private final RatingService ratings;
    private final RecommendationRatingService recommendationRatings;
    private final CandidateService candidates;

    public FrontendAssessmentController(FrontendAssessmentService forms, RatingService ratings,
            RecommendationRatingService recommendationRatings, CandidateService candidates) {
        this.forms = forms;
        this.ratings = ratings;
        this.recommendationRatings = recommendationRatings;
        this.candidates = candidates;
    }

    @GetMapping("/movies/{id}/rating")
    FrontendAssessment.Rating rating(@PathVariable UUID id, CsrfToken token) { return forms.rating(id, csrf(token)); }

    @GetMapping("/recommendations/{id}/rating")
    FrontendAssessment.Rating recommendationRating(@PathVariable String id, CsrfToken token) {
        return forms.recommendationRating(id, csrf(token));
    }

    @GetMapping("/recommendations/{id}/preferences")
    FrontendAssessment.Preferences preferences(@PathVariable String id,
            @RequestParam(defaultValue = "false") boolean rewatch, CsrfToken token) {
        return forms.preferences(id, rewatch, csrf(token));
    }

    @GetMapping("/recommendations/feedback")
    FrontendAssessment.Feedback feedback(@RequestParam(defaultValue = "0") int page, CsrfToken token) {
        return forms.feedback(page, csrf(token));
    }

    @PostMapping(value = "/movies/{id}/rating", consumes = "application/x-www-form-urlencoded")
    FrontendAssessment.Saved save(@PathVariable UUID id, @RequestParam String score,
            @RequestParam(required = false) Long version) {
        ratings.save(id, score, version);
        return new FrontendAssessment.Saved();
    }

    @PostMapping(value = "/movies/{id}/rating/delete", consumes = "application/x-www-form-urlencoded")
    FrontendAssessment.Saved delete(@PathVariable UUID id, @RequestParam(required = false) Long version) {
        ratings.delete(id, version);
        return new FrontendAssessment.Saved();
    }

    @PostMapping(value = "/recommendations/{id}/rating", consumes = "application/x-www-form-urlencoded")
    FrontendAssessment.Saved recommendationSave(@PathVariable String id, @RequestParam String score,
            @RequestParam(required = false) Long version,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        recommendationRatings.save(id, score, version, date);
        return new FrontendAssessment.Saved();
    }

    @PostMapping(value = "/recommendations/{id}/interest", consumes = "application/x-www-form-urlencoded")
    FrontendAssessment.Saved interest(@PathVariable String id, @RequestParam String strategy,
            @RequestParam(defaultValue = "false") boolean rewatch) {
        candidates.markInterest(id, strategy, rewatch);
        return new FrontendAssessment.Saved();
    }

    @PostMapping(value = "/recommendations/{id}/interest/delete", consumes = "application/x-www-form-urlencoded")
    FrontendAssessment.Saved undoInterest(@PathVariable String id, @RequestParam String strategy, @RequestParam UUID interestId) {
        candidates.undoInterest(id, strategy, interestId);
        return new FrontendAssessment.Saved();
    }

    @PostMapping(value = "/recommendations/{id}/feedback", consumes = "application/x-www-form-urlencoded")
    FrontendAssessment.Saved dismiss(@PathVariable String id, @RequestParam(required = false) Long version) {
        candidates.dismiss(id, version);
        return new FrontendAssessment.Saved();
    }

    @PostMapping(value = "/movies/{id}/feedback/delete", consumes = "application/x-www-form-urlencoded")
    FrontendAssessment.Saved undoFeedback(@PathVariable UUID id, @RequestParam(required = false) Long version) {
        candidates.undoFeedback(id, version);
        return new FrontendAssessment.Saved();
    }

    private static FrontendMovie.Csrf csrf(CsrfToken token) {
        return new FrontendMovie.Csrf(token.getHeaderName(), token.getToken());
    }
}
