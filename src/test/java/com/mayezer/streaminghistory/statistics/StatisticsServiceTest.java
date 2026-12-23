package com.mayezer.streaminghistory.statistics;

import java.time.LocalDate;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.statistics.StatisticsData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class StatisticsServiceTest {
    final StatisticsRepository repository = mock(StatisticsRepository.class);
    final StatisticsService service = new StatisticsService(repository);

    static Stream<Filter> invalidPeriods() {
        return Stream.of(null, new Filter(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 1)),
                new Filter(LocalDate.of(0, 1, 1), null), new Filter(null, LocalDate.of(10000, 1, 1)));
    }
    @ParameterizedTest @MethodSource("invalidPeriods")
    void rejectsInvalidPeriodsBeforeQuerying(Filter filter) {
        assertThatThrownBy(() -> service.report(filter)).isInstanceOfSatisfying(HistoryProblem.class,
                error -> assertThat(error.status()).isEqualTo(400));
        verifyNoInteractions(repository);
    }
}
