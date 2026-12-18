package com.mayezer.streaminghistory.ratings;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.mayezer.streaminghistory.history.HistoryProblem;

public record PersonalRating(UUID movieId, Integer scoreTenths, Instant updatedAt, long version) {
    public String score() { return scoreTenths == null ? "" : format(scoreTenths); }
    public String label() { return scoreTenths == null ? "Sem nota" : score() + " / 10"; }

    public static String format(int tenths) { return (tenths / 10) + "," + (tenths % 10); }

    public static int parse(String text) {
        String value = text == null ? "" : text.strip();
        if (!value.matches("(?:[0-9]|10)(?:[.,][0-9])?")) invalid();
        int tenths = new BigDecimal(value.replace(',', '.')).movePointRight(1).intValueExact();
        if (tenths > 100) invalid();
        return tenths;
    }

    private static void invalid() {
        throw new HistoryProblem(422, "Nota: informe de 0 a 10, com no máximo uma casa decimal (ex.: 9,5). Para ficar sem nota, use Remover nota.");
    }
}
