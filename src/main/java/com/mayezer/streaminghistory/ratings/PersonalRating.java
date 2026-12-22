package com.mayezer.streaminghistory.ratings;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.mayezer.streaminghistory.history.HistoryProblem;

public record PersonalRating(UUID movieId, Integer scoreTenths, Instant updatedAt, long version) {
    public enum Reaction {
        DISLIKE("Deslike", "👎", 0, 25), ONCE("Uma vez só", "🎬", 26, 50),
        LIKE("Like", "👍", 51, 75), LOVE("Amei", "👍👍", 76, 100);

        private final String label;
        private final String icon;
        private final int minimum;
        private final int maximum;
        Reaction(String label, String icon, int minimum, int maximum) {
            this.label = label; this.icon = icon; this.minimum = minimum; this.maximum = maximum;
        }
        public String getLabel() { return label; }
        public String getIcon() { return icon; }
        public String getMinimumScore() { return format(minimum); }
        public String getScore() { return format(maximum); }

        public static Reaction from(Integer tenths) {
            if (tenths == null) return null;
            for (Reaction reaction : values())
                if (tenths >= reaction.minimum && tenths <= reaction.maximum) return reaction;
            throw new IllegalArgumentException("Avaliação fora das faixas permitidas.");
        }
    }

    public String score() { return scoreTenths == null ? "" : format(scoreTenths); }
    public Reaction reaction() { return Reaction.from(scoreTenths); }
    public String label() { return label(scoreTenths); }
    public static String label(Integer tenths) {
        Reaction reaction = Reaction.from(tenths);
        return reaction == null ? "Sem avaliação" : reaction.getLabel();
    }

    public static String format(int tenths) { return (tenths / 10) + "," + (tenths % 10); }

    public static int parse(String text) {
        String value = text == null ? "" : text.strip();
        if (!value.matches("(?:[0-9]|10)(?:[.,][0-9])?")) invalid();
        int tenths = new BigDecimal(value.replace(',', '.')).movePointRight(1).intValueExact();
        if (tenths > 100) invalid();
        return tenths;
    }

    private static void invalid() {
        throw new HistoryProblem(422, "Avaliação: selecione uma opção válida. Para ficar sem avaliação, use Remover avaliação.");
    }
}
