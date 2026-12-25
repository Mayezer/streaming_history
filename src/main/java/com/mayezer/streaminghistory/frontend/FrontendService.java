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
}
