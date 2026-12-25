package com.mayezer.streaminghistory.frontend;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.mayezer.streaminghistory.ratings.PersonalRating.Reaction;

public record FrontendHistory(List<Movie> items, int number, long total, boolean hasNext,
        List<ReactionOption> reactions) {
    public record Movie(UUID id, String title, Integer year, long viewings, LocalDate lastDate, String ratingLabel) {}
    public record ReactionOption(String label, String minimumScore, String score) {}

    public static List<ReactionOption> reactionOptions() {
        return Arrays.stream(Reaction.values()).map(reaction -> new ReactionOption(
                reaction.getLabel(), reaction.getMinimumScore(), reaction.getScore())).toList();
    }
}
