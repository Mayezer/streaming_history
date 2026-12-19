package com.mayezer.streaminghistory.imports;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ImportData {
    private ImportData() {}

    public enum State {
        WAITING("Aguardando conciliação"), REJECTED("Rejeitado");
        private final String label;
        State(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    public record Item(int rowNumber, String originalTitle, String searchTitle, String originalDateText,
            LocalDate observedDate, State state, String reason) {}
    public record Batch(UUID id, String sourceScope, String formatVersion, String parserVersion,
            Instant createdAt, long total, long waiting, long rejected) {}
    public record Report(Batch batch, List<Item> items, int number) {
        public boolean hasNext() { return ((long) number + 1) * 25 < batch.total(); }
    }
}
