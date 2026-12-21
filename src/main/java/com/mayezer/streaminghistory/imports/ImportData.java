package com.mayezer.streaminghistory.imports;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ImportData {
    private ImportData() {}

    public enum State {
        WAITING("Aguardando processamento"), REJECTED("Rejeitado"),
        PENDING_MATCH("Escolha a obra"), PENDING_DUPLICATE("Possível sobreposição"), CONFLICT("Conflito"),
        ADDED("Adicionado"), LINKED_EXISTING("Associado a visualização"), DUPLICATE("Duplicado confirmado"), IGNORED("Ignorado");
        private final String label;
        State(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    public record Item(int rowNumber, String originalTitle, String searchTitle, String originalDateText,
            LocalDate observedDate, State state, String reason, UUID id, long version, UUID sourceRecordId) {
        public Item(int rowNumber, String originalTitle, String searchTitle, String originalDateText,
                LocalDate observedDate, State state, String reason) {
            this(rowNumber, originalTitle, searchTitle, originalDateText, observedDate, state, reason, null, 0, null);
        }
    }
    public record Batch(UUID id, String sourceScope, String formatVersion, String parserVersion,
            Instant createdAt, long total, long waiting, long rejected, String state, String lastError,
            long added, long linked, long duplicates, long ignored, long pending) {
        public String stateLabel() {
            return switch (state) {
                case "RECEIVED" -> "Recebido";
                case "PROCESSING" -> "Processando";
                case "AWAITING_REVIEW" -> "Aguardando revisão";
                case "COMPLETED" -> "Concluído";
                case "COMPLETED_WITH_ISSUES" -> "Concluído com ressalvas";
                case "FAILED" -> "Falha; retome o processamento";
                case "INTERRUPTED" -> "Interrompido; pronto para retomar";
                default -> throw new IllegalStateException("Estado de lote desconhecido");
            };
        }
    }
    public record Receipt(UUID id, UUID eventId, boolean suppressed, long version, String scope) {}
    public record EventChoice(UUID id, UUID movieId, String title, Integer year, LocalDate date,
            String precision, String completion, String origin, long version, long sources, String details) {}
    public record ReceiptChoice(Receipt receipt, EventChoice event) {}
    public record Review(UUID batchId, Item item, Receipt receipt, EventChoice event,
            com.mayezer.streaminghistory.history.HistoryData.Page<ReceiptChoice> receipts,
            com.mayezer.streaminghistory.history.HistoryData.Page<EventChoice> events) {}
    public enum Action { NEW, LINK, DUPLICATE, IGNORE, CORRECT, MOVE, REASSIGN, RECREATE, FORGET }
    public record Decision(long version, Action action, UUID movieId, UUID eventId, UUID receiptId,
            Long targetVersion, Long eventVersion, Long receiptVersion, Boolean confirmed, String reason, String title,
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            LocalDate date, String orphan) {}
    public record Report(Batch batch, List<Item> items, int number) {
        public boolean hasNext() { return ((long) number + 1) * 25 < batch.total(); }
    }
}
