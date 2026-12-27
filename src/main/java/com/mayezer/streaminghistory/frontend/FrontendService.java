package com.mayezer.streaminghistory.frontend;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.history.HistoryData;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.statistics.StatisticsData;
import com.mayezer.streaminghistory.statistics.StatisticsService;

@Service
public class FrontendService {
    private final HistoryService history;
    private final StatisticsService statistics;

    public FrontendService(HistoryService history, StatisticsService statistics) {
        this.history = history;
        this.statistics = statistics;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FrontendOverview overview() {
        var report = statistics.report(new StatisticsData.Filter(null, null));
        var summary = report.summary();
        var filter = new HistoryData.Filter(null, null, null, null, null, null, "last", 0,
                null, null, null, null, null);
        var recent = history.history(filter).items().stream().limit(6)
                .map(movie -> new FrontendOverview.RecentMovie(movie.id(), movie.title(), movie.year(),
                        movie.total(), movie.lastDate(), movie.ratingLabel())).toList();
        return new FrontendOverview(new FrontendOverview.Metrics(summary.films(), summary.viewings(),
                summary.ratedFilms(), summary.averageLabel(), summary.undatedViewings()), recent, report.generatedAt());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FrontendMovies movies(FrontendMovies.Filter filter) {
        var page = history.search(filter.title(), filter.year(), filter.pageNumber());
        return new FrontendMovies(page.items().stream().map(movie ->
                new FrontendMovies.Movie(movie.id(), movie.title(), movie.year())).toList(),
                page.number(), page.total(), page.hasNext());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FrontendHistory history(HistoryData.Filter filter) {
        var page = history.history(filter);
        var movies = page.items().stream().map(movie -> new FrontendHistory.Movie(movie.id(), movie.title(),
                movie.year(), movie.total(), movie.lastDate(), movie.ratingLabel())).toList();
        return new FrontendHistory(movies, page.number(), page.total(), page.hasNext(), FrontendHistory.reactionOptions());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FrontendStatistics statistics(StatisticsData.Filter filter) {
        var report = statistics.report(filter);
        var summary = report.summary();
        return new FrontendStatistics(new FrontendStatistics.Summary(summary.films(), summary.viewings(),
                summary.ratedFilms(), summary.averageLabel(), summary.undatedViewings()),
                report.periods().stream().map(row -> new FrontendStatistics.Period(row.year(), row.films(), row.viewings())).toList(),
                report.genres().stream().map(row -> new FrontendStatistics.Genre(row.id(), row.label(), row.films(), row.viewings())).toList(),
                report.generatedAt());
    }
}
