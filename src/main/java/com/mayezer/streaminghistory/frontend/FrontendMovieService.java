package com.mayezer.streaminghistory.frontend;

import java.util.Arrays;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.history.HistoryData.*;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.ratings.RatingService;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class FrontendMovieService {
    private final HistoryService history;
    private final RatingService ratings;

    public FrontendMovieService(HistoryService history, RatingService ratings) {
        this.history = history;
        this.ratings = ratings;
    }

    public FrontendMovie movie(UUID id, int page) {
        var movie = history.movie(id);
        var summary = history.summary(id);
        var rating = ratings.rating(id);
        var events = history.viewings(id, page);
        return new FrontendMovie(movie, summary.total(), summary.lastDate(), rating.label(),
                rating.scoreTenths() == null ? null : rating.score(),
                events.items().stream().map(FrontendMovie.Event::from).toList(), events.number(), events.hasNext());
    }

    public FrontendMovie.Form newViewing(UUID movieId, FrontendMovie.Csrf csrf) {
        return form(null, ViewingForm.empty(movieId), csrf);
    }

    public FrontendMovie.Form existingViewing(UUID id, FrontendMovie.Csrf csrf) {
        return form(id, ViewingForm.from(history.viewing(id)), csrf);
    }

    private FrontendMovie.Form form(UUID eventId, ViewingForm form, FrontendMovie.Csrf csrf) {
        return new FrontendMovie.Form(history.movie(form.movieId()), eventId, FrontendMovie.Fields.from(form),
                Arrays.stream(Precision.values()).map(p -> new FrontendMovie.Option(p.name(), p.getLabel())).toList(),
                Arrays.stream(Completion.values()).map(c -> new FrontendMovie.Option(c.name(), c.getLabel())).toList(), csrf);
    }
}
