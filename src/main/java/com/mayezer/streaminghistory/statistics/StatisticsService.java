package com.mayezer.streaminghistory.statistics;

import java.time.LocalDate;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.statistics.StatisticsData.*;

@Service
public class StatisticsService {
    private final StatisticsRepository repository;
    public StatisticsService(StatisticsRepository repository) { this.repository = repository; }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(Filter filter) {
        if (filter == null || !valid(filter.from()) || !valid(filter.to())
                || (filter.from() != null && filter.to() != null && filter.from().isAfter(filter.to()))) {
            throw new HistoryProblem(400, "Período inválido: confira a ordem das datas e use anos entre 1 e 9999.");
        }
        return repository.report(filter);
    }

    private static boolean valid(LocalDate date) { return date == null || (date.getYear() >= 1 && date.getYear() <= 9999); }
}
