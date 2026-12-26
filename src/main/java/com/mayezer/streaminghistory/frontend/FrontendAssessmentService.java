package com.mayezer.streaminghistory.frontend;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.recommendations.CandidateService;
import com.mayezer.streaminghistory.recommendations.RecommendationRatingService;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class FrontendAssessmentService {
    private final HistoryService history;
    private final RatingService ratings;
    private final CandidateService candidates;
    private final RecommendationRatingService recommendationRatings;

    public FrontendAssessmentService(HistoryService history, RatingService ratings,
            CandidateService candidates, RecommendationRatingService recommendationRatings) {
        this.history = history;
        this.ratings = ratings;
        this.candidates = candidates;
        this.recommendationRatings = recommendationRatings;
    }

    public FrontendAssessment.Rating rating(UUID id, FrontendMovie.Csrf csrf) {
        var movie = history.movie(id);
        return FrontendAssessment.Rating.from(id, null, movie.title(), movie.year(), history.summary(id).total(),
                ratings.rating(id), csrf);
    }

    public FrontendAssessment.Rating recommendationRating(String id, FrontendMovie.Csrf csrf) {
        var form = recommendationRatings.form(id);
        var candidate = form.candidate();
        var film = candidate.snapshot().film();
        return FrontendAssessment.Rating.from(candidate.localId(), id, film.title(), film.year(),
                candidate.localId() == null ? 0 : history.summary(candidate.localId()).total(), form.rating(), csrf);
    }

    public FrontendAssessment.Preferences preferences(String id, boolean rewatch, FrontendMovie.Csrf csrf) {
        if (!id.matches("Q[1-9][0-9]{0,14}")) throw new HistoryProblem(400, "Identificador de filme inválido.");
        var ranking = rewatch ? candidates.rewatchRecommendations() : candidates.recommendations();
        var candidate = ranking.items().stream().map(item -> item.candidate())
                .filter(item -> item.snapshot().film().id().equals(id)).findFirst()
                .orElseThrow(() -> new HistoryProblem(404, "Este filme não está nas recomendações atuais."));
        var film = candidate.snapshot().film();
        var interest = candidates.interests(ranking.strategy()).get(id);
        return new FrontendAssessment.Preferences(id, film.title(), film.year(), Long.toString(candidate.version()),
                ranking.strategy(), rewatch, interest == null ? null : interest.id(),
                interest == null ? null : interest.createdAt(), csrf);
    }

    public FrontendAssessment.Feedback feedback(int page, FrontendMovie.Csrf csrf) {
        var result = candidates.feedback(page);
        return new FrontendAssessment.Feedback(result.items().stream().map(item -> new FrontendAssessment.Dismissed(
                item.movieId(), item.title(), item.year(), Long.toString(item.version()), item.updatedAt())).toList(),
                result.number(), result.total(), result.hasNext(), csrf);
    }
}
