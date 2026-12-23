package com.mayezer.streaminghistory.recommendations;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.ratings.PersonalRating;
import com.mayezer.streaminghistory.ratings.RatingService;
import static com.mayezer.streaminghistory.history.HistoryData.*;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;

@Service
@Transactional
public class RecommendationRatingService {
    public record Form(Candidate candidate, PersonalRating rating) {}
    private final CandidateRepository candidates;
    private final RatingService ratings;
    private final HistoryService history;

    public RecommendationRatingService(CandidateRepository candidates, RatingService ratings, HistoryService history) {
        this.candidates = candidates;
        this.ratings = ratings;
        this.history = history;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Form form(String externalId) {
        validateId(externalId);
        var candidate = candidates.pool().items().stream().filter(c -> c.snapshot().film().id().equals(externalId))
                .findFirst().or(() -> candidates.rewatchPool().items().stream().filter(c -> c.snapshot().film().id().equals(externalId)).findFirst())
                .orElseThrow(() -> new HistoryProblem(404, "Este filme não está nas recomendações atuais."));
        return new Form(candidate, candidate.localId() == null ? new PersonalRating(null, null, null, 0)
                : ratings.rating(candidate.localId()));
    }

    public void save(String externalId, String score, Long version, LocalDate date) {
        validateId(externalId);
        PersonalRating.parse(score);
        if (version == null || version < 0) throw new HistoryProblem(422, "Recarregue a página antes de avaliar.");
        // A identidade vem do catálogo local; a transação abrange nota e confirmação de visualização.
        UUID movieId = candidates.feedbackMovie(externalId);
        ratings.save(movieId, score, version);
        if (history.summary(movieId).total() == 0) {
            history.add(new ViewingForm(movieId, UUID.randomUUID(), 0L, date, null, null, null,
                    date == null ? Precision.UNKNOWN : Precision.DATE, null, Completion.UNKNOWN, false));
        }
    }

    private static void validateId(String externalId) {
        if (externalId == null || !externalId.matches("Q[1-9][0-9]{0,14}")) {
            throw new HistoryProblem(400, "Identificador de filme inválido.");
        }
    }
}
