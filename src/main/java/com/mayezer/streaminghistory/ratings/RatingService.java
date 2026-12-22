package com.mayezer.streaminghistory.ratings;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.history.HistoryProblem;

@Service
@Transactional
public class RatingService {
    private final RatingRepository repository;

    public RatingService(RatingRepository repository) { this.repository = repository; }

    @Transactional(readOnly = true)
    public PersonalRating rating(UUID movieId) { return find(movieId, false); }

    public void save(UUID movieId, String score, Long version) {
        int tenths = PersonalRating.parse(score);
        PersonalRating current = forChange(movieId, version);
        repository.advanceVersion(movieId);
        repository.save(movieId, tenths, current.version() + 1);
    }

    public void delete(UUID movieId, Long version) {
        PersonalRating current = forChange(movieId, version);
        if (current.scoreTenths() == null) throw new HistoryProblem(409, "Este filme já está sem avaliação. Recarregue a página.");
        repository.advanceVersion(movieId);
        repository.delete(movieId);
    }

    private PersonalRating forChange(UUID movieId, Long version) {
        if (version == null || version < 0) throw new HistoryProblem(422, "Versão: recarregue o filme antes de alterar a avaliação.");
        PersonalRating current = find(movieId, true);
        if (current.version() != version) throw new HistoryProblem(409, "A avaliação foi alterada. Recarregue o filme antes de tentar novamente.");
        return current;
    }

    private PersonalRating find(UUID movieId, boolean lock) {
        return repository.find(movieId, lock).orElseThrow(() -> new HistoryProblem(404, "Filme não encontrado."));
    }
}
