package com.mayezer.streaminghistory.imports;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.history.HistoryData.Page;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.imports.ImportData.*;

@Service
@Transactional
public class ReconciliationService {
    private final JdbcTemplate jdbc;
    public ReconciliationService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private void lockBatch(UUID batch) {
        // Serializa decisões entre lotes; o lock de sessão do worker usa outra chave.
        jdbc.execute("SELECT pg_advisory_xact_lock(72819341)");
        if (jdbc.queryForList("SELECT id FROM import_batch WHERE id = ? FOR UPDATE", UUID.class, batch).isEmpty())
            throw new HistoryProblem(404, "Lote não encontrado.");
    }

    public void begin(UUID batch) {
        lockBatch(batch);
        jdbc.update("UPDATE import_batch SET state = 'PROCESSING', last_error = NULL WHERE id = ?", batch);
    }

    public boolean processNext(UUID batch) {
        lockBatch(batch);
        var items = jdbc.query("SELECT * FROM import_item WHERE batch_id = ? AND state = 'WAITING' ORDER BY row_number LIMIT 1 FOR UPDATE",
                ImportRepository::item, batch);
        if (items.isEmpty()) { settle(batch, true); return false; }
        Item item = items.getFirst();
        String scope = scope(batch);
        boolean overlap = jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM source_record WHERE source = 'NETFLIX' AND source_scope = ? AND source_fingerprint = ?)
                    OR EXISTS(SELECT 1 FROM import_item WHERE batch_id = ? AND id <> ?
                        AND md5(lower(btrim(original_title))) = md5(lower(btrim(?))) AND observed_date = ?)
                    OR EXISTS(SELECT 1 FROM viewing_event v JOIN movie_catalog_display m ON m.id = v.movie_id
                        WHERE v.observed_date = ? AND lower(m.user_title) = lower(?))
                """, Boolean.class, scope, fingerprint(scope, item), batch, item.id(), item.originalTitle(),
                item.observedDate(), item.observedDate(), item.searchTitle());
        jdbc.update("UPDATE import_item SET state = ?, version = version + 1 WHERE id = ?",
                overlap ? "PENDING_DUPLICATE" : "PENDING_MATCH", item.id());
        return true;
    }

    public void failed(UUID batch) {
        lockBatch(batch);
        jdbc.update("UPDATE import_batch SET state = 'FAILED', last_error = 'Processamento interrompido. Os itens confirmados foram preservados; tente retomar.' WHERE id = ?", batch);
    }

    private String scope(UUID batch) {
        return jdbc.queryForObject("SELECT source_scope FROM import_batch WHERE id = ?", String.class, batch);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Review review(UUID batch, UUID id, UUID movie, int receiptPage, int eventPage) {
        if (receiptPage < 0 || eventPage < 0) throw new HistoryProblem(400, "Página inválida.");
        Item item = item(batch, id, false);
        Receipt receipt = item.sourceRecordId() == null ? null : receipt(item.sourceRecordId());
        String scope = scope(batch);
        String where = " FROM source_record WHERE source = 'NETFLIX' AND source_scope = ? AND source_fingerprint = ?";
        String hash = fingerprint(scope, item);
        var receipts = new Page<>(jdbc.query("SELECT *" + where + " ORDER BY id LIMIT 25 OFFSET ?",
                ReconciliationService::receipt, scope, hash, (long) receiptPage * 25).stream()
                .map(r -> new ReceiptChoice(r, r.suppressed() ? null : event(r.eventId(), false))).toList(), receiptPage,
                jdbc.queryForObject("SELECT count(*)" + where, Long.class, scope, hash));
        String eventsWhere = " WHERE v.observed_date = ? AND (CAST(? AS uuid) IS NULL OR v.movie_id = ?)";
        var events = new Page<>(jdbc.query(EVENTS + eventsWhere + " ORDER BY v.id LIMIT 25 OFFSET ?",
                ReconciliationService::event, item.observedDate(), movie, movie, (long) eventPage * 25), eventPage,
                jdbc.queryForObject("SELECT count(*) FROM viewing_event v" + eventsWhere, Long.class, item.observedDate(), movie, movie));
        return new Review(batch, item, receipt, receipt == null || receipt.suppressed() ? null : event(receipt.eventId(), false), receipts, events);
    }

    public void decide(UUID batch, UUID id, Decision d) {
        lockBatch(batch);
        Item item = item(batch, id, true);
        if (d.version() < 0 || d.version() != item.version()) conflict();
        if (d.action() == null) invalid("Escolha uma decisão.");
        if (!Boolean.TRUE.equals(d.confirmed())) invalid("Confirme a decisão depois de revisar a prévia e as possíveis sobreposições.");
        Receipt current = item.sourceRecordId() == null ? null : receipt(item.sourceRecordId());
        var affected = new java.util.LinkedHashSet<UUID>();
        affected.add(batch);
        if (current != null) affected.addAll(jdbc.queryForList("SELECT DISTINCT batch_id FROM import_item WHERE source_record_id = ?", UUID.class, current.id()));
        if (current != null && (d.receiptVersion() == null || current.version() != d.receiptVersion())) conflict();
        switch (d.action()) {
            case CORRECT -> {
                requireUnresolved(item);
                if (d.title() == null || d.title().isBlank() || d.title().codePointCount(0, d.title().length()) > 500
                        || d.date() == null || d.date().getYear() < 2000 || d.date().getYear() > 2099)
                    invalid("Correção: informe título de até 500 caracteres e data entre 2000 e 2099.");
                jdbc.update("UPDATE import_item SET search_title = ?, observed_date = ?, state = 'WAITING', reason = NULL, version = version + 1 WHERE id = ?",
                        d.title().strip(), d.date(), id);
            }
            case IGNORE -> {
                requireUnresolved(item);
                jdbc.update("UPDATE import_item SET state = 'IGNORED', reason = ?, version = version + 1 WHERE id = ?", reason(d.reason()), id);
            }
            case NEW, LINK -> {
                requireUnresolved(item);
                requireValid(item);
                if (d.action() == Action.LINK && d.targetVersion() == null) invalid("Recarregue a visualização escolhida.");
                UUID event = d.action() == Action.NEW ? createEvent(item, d.movieId()) : target(item, d.eventId(), d.targetVersion()).id();
                UUID receipt = UUID.randomUUID();
                jdbc.update("INSERT INTO source_record(id, source, source_scope, source_fingerprint, viewing_event_id) VALUES (?, 'NETFLIX', ?, ?, ?)",
                        receipt, scope(batch), fingerprint(scope(batch), item), event);
                confirm(item, receipt, d.action() == Action.NEW ? "ADDED" : "LINKED_EXISTING");
            }
            case DUPLICATE -> {
                requireUnresolved(item);
                requireValid(item);
                Receipt previous = receipt(d.receiptId());
                if (!previous.scope().equals(scope(batch)) || !jdbc.queryForObject("SELECT source_fingerprint = ? FROM source_record WHERE id = ?",
                        Boolean.class, fingerprint(scope(batch), item), previous.id()))
                    invalid("Escolha uma procedência candidata deste mesmo perfil e conteúdo original.");
                if (d.targetVersion() == null || d.targetVersion() != previous.version()) conflict();
                if (!previous.suppressed()) {
                    if (d.eventVersion() == null) conflict();
                    target(item, previous.eventId(), d.eventVersion());
                }
                confirm(item, previous.id(), "DUPLICATE");
            }
            case MOVE -> {
                requireReceipt(current);
                if (d.targetVersion() == null) conflict();
                EventChoice event = target(null, current.eventId(), d.targetVersion());
                requireMovie(d.movieId());
                jdbc.update("UPDATE viewing_event SET movie_id = ?, version = version + 1, updated_at = current_timestamp WHERE id = ?", d.movieId(), event.id());
                jdbc.update("UPDATE source_record SET version = version + 1 WHERE viewing_event_id = ?", event.id());
                jdbc.update("UPDATE import_item SET version = version + 1 WHERE source_record_id IN (SELECT id FROM source_record WHERE viewing_event_id = ?)", event.id());
            }
            case REASSIGN -> {
                requireReceipt(current);
                if (d.targetVersion() == null || (d.eventId() != null && d.eventVersion() == null)) conflict();
                EventChoice old = target(null, current.eventId(), d.targetVersion());
                UUID next = d.eventId() == null ? createEvent(item, d.movieId()) : target(item, d.eventId(), d.eventVersion()).id();
                if (old.id().equals(next)) invalid("Escolha outra visualização para desvincular esta origem.");
                jdbc.update("UPDATE source_record SET viewing_event_id = ?, version = version + 1 WHERE id = ?", next, current.id());
                jdbc.update("UPDATE import_item SET state = 'LINKED_EXISTING', version = version + 1 WHERE source_record_id = ?", current.id());
                orphan(old, d.orphan());
            }
            case RECREATE -> {
                if (current == null || !current.suppressed()) invalid("Somente uma origem suprimida pode ser recriada explicitamente.");
                UUID event = createEvent(item, d.movieId());
                jdbc.update("UPDATE source_record SET suppressed = false, viewing_event_id = ?, version = version + 1 WHERE id = ?", event, current.id());
                jdbc.update("UPDATE import_item SET version = version + 1 WHERE source_record_id = ?", current.id());
            }
            case FORGET -> {
                if (current == null) invalid("Este item não possui procedência para excluir.");
                reason(d.reason());
                if (!current.suppressed() && d.targetVersion() == null) conflict();
                EventChoice old = current.suppressed() ? null : target(null, current.eventId(), d.targetVersion());
                jdbc.update("UPDATE import_item SET source_record_id = NULL, state = 'IGNORED', reason = 'Procedência excluída explicitamente; reimportações exigirão nova revisão.', version = version + 1 WHERE source_record_id = ?", current.id());
                jdbc.update("DELETE FROM source_record WHERE id = ?", current.id());
                if (old != null) orphan(old, d.orphan());
            }
        }
        affected.forEach(other -> settle(other, false));
    }

    private void orphan(EventChoice old, String decision) {
        long sources = jdbc.queryForObject("SELECT count(*) FROM source_record WHERE viewing_event_id = ?", Long.class, old.id());
        if (sources != 0 || "MANUAL".equals(old.origin())) return;
        if ("KEEP".equals(decision)) jdbc.update("UPDATE viewing_event SET origin = 'MANUAL', version = version + 1, updated_at = current_timestamp WHERE id = ?", old.id());
        else if ("DELETE".equals(decision)) jdbc.update("DELETE FROM viewing_event WHERE id = ?", old.id());
        else invalid("A visualização anterior ficará sem evidências. Escolha mantê-la como confirmação manual ou removê-la.");
    }

    private UUID createEvent(Item item, UUID movie) {
        requireValid(item);
        requireMovie(movie);
        jdbc.update("INSERT INTO platform(id, slug, display_name) VALUES (?, 'netflix', 'Netflix') ON CONFLICT (slug) DO NOTHING", UUID.randomUUID());
        UUID event = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO viewing_event(id, movie_id, observed_date, time_precision, completion, origin, platform_id)
                VALUES (?, ?, ?, 'DATE', 'UNKNOWN', 'IMPORTED', (SELECT id FROM platform WHERE slug = 'netflix'))
                """, event, movie, item.observedDate());
        return event;
    }

    private void requireMovie(UUID movie) {
        if (movie == null || jdbc.queryForList("SELECT id FROM movie WHERE id = ?", UUID.class, movie).isEmpty())
            invalid("Escolha um filme local confirmado; cadastre ou adicione a obra pelo catálogo primeiro.");
    }

    private EventChoice target(Item item, UUID id, Long version) {
        if (id == null) invalid("Escolha uma visualização existente.");
        EventChoice target = event(id, true);
        if (version != null && target.version() != version) conflict();
        if (item != null && !java.util.Objects.equals(target.date(), item.observedDate())) invalid("As datas são diferentes. Corrija a entrada antes de associar.");
        return target;
    }

    private static final String EVENTS = """
            SELECT v.*, m.user_title, m.user_year, p.display_name AS event_platform,
                (SELECT count(*) FROM source_record s WHERE s.viewing_event_id = v.id) AS sources
            FROM viewing_event v JOIN movie_catalog_display m ON m.id = v.movie_id
            LEFT JOIN platform p ON p.id = v.platform_id
            """;
    private EventChoice event(UUID id, boolean lock) {
        return jdbc.query(EVENTS + " WHERE v.id = ?" + (lock ? " FOR UPDATE OF v" : ""), ReconciliationService::event, id)
                .stream().findFirst().orElseThrow(() -> new HistoryProblem(409, "A visualização não existe mais. Recarregue a revisão."));
    }
    private static EventChoice event(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new EventChoice(rs.getObject("id", UUID.class), rs.getObject("movie_id", UUID.class), rs.getString("user_title"),
                rs.getObject("user_year", Integer.class), rs.getObject("observed_date", java.time.LocalDate.class),
                rs.getString("time_precision"), rs.getString("completion"), rs.getString("origin"), rs.getLong("version"), rs.getLong("sources"), eventDetails(rs));
    }
    private static String eventDetails(java.sql.ResultSet rs) throws java.sql.SQLException {
        String precision = com.mayezer.streaminghistory.history.HistoryData.Precision.valueOf(rs.getString("time_precision")).getLabel();
        String completion = com.mayezer.streaminghistory.history.HistoryData.Completion.valueOf(rs.getString("completion")).getLabel();
        return precision + (rs.getObject("local_time") == null ? "" : " · Hora: " + rs.getObject("local_time"))
                + (rs.getObject("utc_offset_minutes") == null ? "" : " · Deslocamento UTC em minutos: " + rs.getObject("utc_offset_minutes"))
                + (rs.getString("zone_id") == null ? "" : " · Fuso: " + rs.getString("zone_id"))
                + " · " + completion + " · Plataforma: " + java.util.Objects.toString(rs.getString("event_platform"), "desconhecida");
    }
    private Receipt receipt(UUID id) {
        return jdbc.query("SELECT * FROM source_record WHERE id = ?", ReconciliationService::receipt, id).stream().findFirst()
                .orElseThrow(() -> new HistoryProblem(409, "A procedência mudou. Recarregue a revisão."));
    }
    private static Receipt receipt(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Receipt(rs.getObject("id", UUID.class), rs.getObject("viewing_event_id", UUID.class), rs.getBoolean("suppressed"),
                rs.getLong("version"), rs.getString("source_scope"));
    }
    private Item item(UUID batch, UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM import_item WHERE batch_id = ? AND id = ?" + (lock ? " FOR UPDATE" : ""),
                ImportRepository::item, batch, id).stream().findFirst().orElseThrow(() -> new HistoryProblem(404, "Item não encontrado neste lote."));
    }
    private void confirm(Item item, UUID receipt, String state) {
        jdbc.update("UPDATE import_item SET source_record_id = ?, state = ?, reason = NULL, version = version + 1 WHERE id = ?", receipt, state, item.id());
    }
    private void settle(UUID batch, boolean finish) {
        jdbc.update("""
                UPDATE import_batch b SET state = CASE
                    WHEN EXISTS(SELECT 1 FROM import_item WHERE batch_id = b.id AND state = 'WAITING') THEN 'RECEIVED'
                    WHEN EXISTS(SELECT 1 FROM import_item WHERE batch_id = b.id AND state IN ('PENDING_MATCH', 'PENDING_DUPLICATE', 'CONFLICT')) THEN 'AWAITING_REVIEW'
                    WHEN EXISTS(SELECT 1 FROM import_item WHERE batch_id = b.id AND state IN ('REJECTED', 'IGNORED')) THEN 'COMPLETED_WITH_ISSUES'
                    ELSE 'COMPLETED' END
                WHERE b.id = ? AND (? OR b.state <> 'PROCESSING')
                """, batch, finish);
    }
    private static void requireUnresolved(Item item) {
        if (item.sourceRecordId() != null) throw new HistoryProblem(409, "Item já confirmado. Use a revisão de procedência para corrigir o vínculo.");
    }
    private static void requireValid(Item item) {
        if (item.observedDate() == null || item.searchTitle().isBlank() || item.state() == State.REJECTED || item.state() == State.IGNORED)
            invalid("Corrija a entrada antes de confirmar uma visualização.");
    }
    private static void requireReceipt(Receipt receipt) {
        if (receipt == null || receipt.suppressed()) invalid("A origem não possui visualização ativa.");
    }
    private static String reason(String text) {
        if (text == null || text.isBlank() || text.length() > 500) invalid("Informe um motivo de 1 a 500 caracteres.");
        return text.strip();
    }
    private static void conflict() { throw new HistoryProblem(409, "Os dados foram alterados. Recarregue a revisão antes de confirmar."); }
    private static void invalid(String message) { throw new HistoryProblem(422, message); }

    private static void field(DataOutputStream data, String value) throws IOException {
        byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        data.writeInt(bytes.length); data.write(bytes);
    }
    static String fingerprint(String scope, Item item) {
        try {
            var bytes = new ByteArrayOutputStream();
            var data = new DataOutputStream(bytes);
            field(data, "netflix-original/1"); field(data, "NETFLIX"); field(data, scope);
            // Usa só campos originais: correções e ordem de outro arquivo não mudam a pista.
            field(data, Normalizer.normalize(item.originalTitle().strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT));
            field(data, item.originalDateText().strip()); field(data, "DATE");
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        } catch (IOException | NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
}
