package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import com.mayezer.streaminghistory.history.HistoryData;
import com.mayezer.streaminghistory.imports.ImportData;

/** Display contracts; only review forms carry exact mutation revisions. */
public final class FrontendImports {
    private FrontendImports() {}
    public record Page<T>(List<T> items, int number, long total, boolean hasNext) {
        static <T> Page<T> from(HistoryData.Page<T> page) {
            return new Page<>(page.items(), page.number(), page.total(), page.hasNext());
        }
    }
    public record Batch(UUID id, String scope, String format, String parser, Instant createdAt,
            String state, String stateLabel, String lastError, long total, long waiting, long rejected,
            long added, long linked, long duplicates, long ignored, long pending) {
        static Batch from(ImportData.Batch b) {
            return new Batch(b.id(), b.sourceScope(), b.formatVersion(), b.parserVersion(), b.createdAt(),
                    b.state(), b.stateLabel(), b.lastError(), b.total(), b.waiting(), b.rejected(),
                    b.added(), b.linked(), b.duplicates(), b.ignored(), b.pending());
        }
    }
    public record Item(UUID id, int rowNumber, String originalTitle, String searchTitle, String originalDateText,
            LocalDate observedDate, String state, String stateLabel, String reason) {
        static Item from(ImportData.Item i) {
            return new Item(i.id(), i.rowNumber(), i.originalTitle(), i.searchTitle(), i.originalDateText(),
                    i.observedDate(), i.state().name(), i.state().getLabel(), i.reason());
        }
    }
    public record Index(Page<Batch> batches, List<String> scopes, String format, int maxBytes, int maxRecords,
            FrontendMovie.Csrf csrf) {}
    public record Report(Batch batch, Page<Item> records, FrontendMovie.Csrf csrf) {}
    public record Receipt(UUID id, UUID eventId, boolean suppressed, String version, String scope) {
        static Receipt from(ImportData.Receipt r) {
            return r == null ? null : new Receipt(r.id(), r.eventId(), r.suppressed(), Long.toString(r.version()), r.scope());
        }
    }
    public record Event(UUID id, UUID movieId, String title, Integer year, LocalDate date,
            String precision, String completion, String origin, String version, long sources, String details) {
        static Event from(ImportData.EventChoice e) {
            return e == null ? null : new Event(e.id(), e.movieId(), e.title(), e.year(), e.date(),
                    e.precision(), e.completion(), e.origin(), Long.toString(e.version()), e.sources(), e.details());
        }
    }
    public record ReceiptChoice(Receipt receipt, Event event) {}
    public record Action(String value, String label, String effect) {}
    public record Review(UUID batchId, Item item, String version, Receipt receipt, Event event,
            Page<ReceiptChoice> receipts, Page<Event> events, Page<HistoryData.Movie> movies,
            HistoryData.Movie selectedMovie, String title, List<Action> actions, FrontendMovie.Csrf csrf) {}
    public record Uploaded(UUID batchId) {}
    public record Accepted(boolean accepted) {}
}
