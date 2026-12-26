package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.mayezer.streaminghistory.ratings.PersonalRating;

/** Mutation tokens are scoped to the explicitly opened assessment forms. */
public final class FrontendAssessment {
    private FrontendAssessment() {}

    public record Choice(String name, String label, String icon, String score) {}
    public record Rating(UUID movieId, String externalId, String title, Integer year, long viewings,
            String version, String ratingScore, String ratingLabel, String reaction,
            List<Choice> choices, FrontendMovie.Csrf csrf) {
        static Rating from(UUID movieId, String externalId, String title, Integer year, long viewings,
                PersonalRating rating, FrontendMovie.Csrf csrf) {
            return new Rating(movieId, externalId, title, year, viewings, Long.toString(rating.version()),
                    rating.scoreTenths() == null ? null : rating.score(), rating.label(),
                    rating.reaction() == null ? null : rating.reaction().name(),
                    Arrays.stream(PersonalRating.Reaction.values())
                            .map(r -> new Choice(r.name(), r.getLabel(), r.getIcon(), r.getScore())).toList(), csrf);
        }
    }
    public record Preferences(String externalId, String title, Integer year, String version,
            String strategy, boolean rewatch, UUID interestId, Instant interestedAt, FrontendMovie.Csrf csrf) {}
    public record Dismissed(UUID movieId, String title, Integer year, String version, Instant updatedAt) {}
    public record Feedback(List<Dismissed> items, int number, long total, boolean hasNext, FrontendMovie.Csrf csrf) {}
    public record Saved(boolean saved) { public Saved() { this(true); } }
}
