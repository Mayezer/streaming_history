package com.mayezer.streaminghistory.ratings;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.history.HistoryData.Filter;

import static org.assertj.core.api.Assertions.*;

class PersonalRatingTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"0|0", "0,0|0", "0.1|1", "9,5|95", "9.5|95", "10|100", "10,0|100", " 8,7 |87"})
    void acceptsExactTenthsAndBothDecimalSeparators(String input, int tenths) {
        assertThat(PersonalRating.parse(input)).isEqualTo(tenths);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "-1", "-0", "+1", "10,1", "11", "9,55", "9.50", "10.00", "NaN", "Infinity",
            "1e1", "9,5.0", ".5", "5,", "01", "9 5", "<script>", "9999999999999999999999999999999999999999"})
    void rejectsInvalidInputWithoutRoundingOrTreatingItAsRemoval(String input) {
        assertThatThrownBy(() -> PersonalRating.parse(input)).isInstanceOfSatisfying(HistoryProblem.class,
                error -> assertThat(error.status()).isEqualTo(422));
    }

    @Test
    void absentZeroAndUpperBoundHaveDistinctLabels() {
        UUID movie = UUID.randomUUID();
        assertThat(new PersonalRating(movie, null, null, 0).label()).isEqualTo("Sem nota");
        assertThat(new PersonalRating(movie, 0, null, 1).label()).isEqualTo("0,0 / 10");
        assertThat(new PersonalRating(movie, 95, null, 2).score()).isEqualTo("9,5");
        assertThat(new PersonalRating(movie, 100, null, 3).label()).isEqualTo("10,0 / 10");
    }

    @Test
    void invalidVersionsAndRatingFiltersFailBeforeDatabaseAccess() {
        RatingService ratings = new RatingService(null);
        UUID movie = UUID.randomUUID();
        for (Long version : new Long[]{null, -1L}) {
            assertThatThrownBy(() -> ratings.save(movie, "9,5", version)).isInstanceOf(HistoryProblem.class);
            assertThatThrownBy(() -> ratings.delete(movie, version)).isInstanceOf(HistoryProblem.class);
        }
        HistoryService history = new HistoryService(null);
        for (Filter filter : new Filter[]{
                filter("9,55", null, false), filter("10,1", null, false),
                filter("9", "8", false), filter("0", null, true)}) {
            assertThatThrownBy(() -> history.history(filter)).isInstanceOfSatisfying(HistoryProblem.class,
                    error -> assertThat(error.status()).isEqualTo(400));
        }
    }

    private Filter filter(String min, String max, boolean unrated) {
        return new Filter(null, null, null, null, null, null, "last", 0, min, max, unrated);
    }
}
