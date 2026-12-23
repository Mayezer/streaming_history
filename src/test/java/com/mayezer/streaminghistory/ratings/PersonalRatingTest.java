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
        assertThat(new PersonalRating(movie, null, null, 0).label()).isEqualTo("Sem avaliação");
        assertThat(new PersonalRating(movie, 0, null, 1).label()).isEqualTo("Deslike");
        assertThat(new PersonalRating(movie, 95, null, 2).score()).isEqualTo("9,5");
        assertThat(new PersonalRating(movie, 100, null, 3).label()).isEqualTo("Amei");
    }

    @ParameterizedTest
    @CsvSource({"0,DISLIKE", "25,DISLIKE", "26,ONCE", "50,ONCE", "51,LIKE", "75,LIKE", "76,LOVE", "100,LOVE"})
    void categorizesLegacyRatingsAtEveryBoundaryWithoutChangingThem(int tenths, PersonalRating.Reaction expected) {
        var rating = new PersonalRating(UUID.randomUUID(), tenths, null, 7);
        assertThat(rating.reaction()).isEqualTo(expected);
        assertThat(rating.label()).isEqualTo(expected.getLabel());
        assertThat(rating.scoreTenths()).isEqualTo(tenths);
        assertThat(rating.version()).isEqualTo(7);
    }

    @Test
    void choicesUseTheApprovedRepresentativeScoresAndAbsenceHasNoReaction() {
        assertThat(PersonalRating.Reaction.values()).extracting(PersonalRating.Reaction::getScore)
                .containsExactly("2,5", "5,0", "7,5", "10,0");
        assertThat(new PersonalRating(UUID.randomUUID(), null, null, 0).reaction()).isNull();
        for (var choice : PersonalRating.Reaction.values())
            assertThat(PersonalRating.Reaction.from(PersonalRating.parse(choice.getScore()))).isEqualTo(choice);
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
        return new Filter(null, null, null, null, null, null, "last", 0, min, max, unrated, null, null);
    }
}
