package com.mayezer.streaminghistory.imports;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryData.Page;
import static com.mayezer.streaminghistory.imports.ImportData.*;

@Repository
public class ImportRepository {
    private final JdbcTemplate jdbc;
    public ImportRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<String> scopes() {
        return jdbc.queryForList("SELECT code FROM import_scope WHERE source = 'NETFLIX' ORDER BY code", String.class);
    }

    @Transactional
    public UUID save(String scope, boolean confirmNewScope, String hash, List<Item> items) {
        if (confirmNewScope) jdbc.update("INSERT INTO import_scope(source, code) VALUES ('NETFLIX', ?) ON CONFLICT DO NOTHING", scope);
        if (jdbc.queryForObject("SELECT count(*) FROM import_scope WHERE source = 'NETFLIX' AND code = ?", Long.class, scope) == 0)
            throw new HistoryProblem(422, "Selecione um perfil existente ou confirme a criação do novo código de perfil.");
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO import_batch(id, source, source_scope, format_version, parser_version, file_sha256)
                VALUES (?, 'NETFLIX', ?, ?, ?, ?) ON CONFLICT (source, source_scope, file_sha256) DO NOTHING
                """, id, scope, NetflixCsvParser.FORMAT, NetflixCsvParser.VERSION, hash);
        // A chave única aguarda a outra transação; só retorna um lote cujo staging já foi confirmado.
        if (inserted == 0) return jdbc.queryForObject("""
                SELECT id FROM import_batch WHERE source = 'NETFLIX' AND source_scope = ? AND file_sha256 = ?
                """, UUID.class, scope, hash);
        jdbc.batchUpdate("""
                INSERT INTO import_item(id, batch_id, row_number, original_title, search_title, original_date_text,
                    observed_date, state, reason) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, items, 500, (ps, item) -> {
                    ps.setObject(1, UUID.randomUUID()); ps.setObject(2, id); ps.setInt(3, item.rowNumber());
                    ps.setString(4, item.originalTitle()); ps.setString(5, item.searchTitle());
                    ps.setString(6, item.originalDateText()); ps.setObject(7, item.observedDate());
                    ps.setString(8, item.state().name()); ps.setString(9, item.reason());
                });
        return id;
    }

    private static final String SUMMARY = """
            SELECT b.*, count(i.id) AS total,
                count(i.id) FILTER (WHERE i.state = 'WAITING') AS waiting,
                count(i.id) FILTER (WHERE i.state = 'REJECTED') AS rejected,
                count(i.id) FILTER (WHERE i.state = 'ADDED') AS added,
                count(i.id) FILTER (WHERE i.state = 'LINKED_EXISTING') AS linked,
                count(i.id) FILTER (WHERE i.state = 'DUPLICATE') AS duplicates,
                count(i.id) FILTER (WHERE i.state = 'IGNORED') AS ignored,
                count(i.id) FILTER (WHERE i.state IN ('PENDING_MATCH', 'PENDING_DUPLICATE', 'CONFLICT')) AS pending
            FROM import_batch b LEFT JOIN import_item i ON i.batch_id = b.id
            """;

    public Page<Batch> batches(int page) {
        return new Page<>(jdbc.query(SUMMARY + " GROUP BY b.id ORDER BY b.created_at DESC, b.id LIMIT 25 OFFSET ?",
                ImportRepository::batch, (long) page * 25), page, jdbc.queryForObject("SELECT count(*) FROM import_batch", Long.class));
    }

    public Report report(UUID id, int page) {
        Batch batch = jdbc.query(SUMMARY + " WHERE b.id = ? GROUP BY b.id", ImportRepository::batch, id)
                .stream().findFirst().orElseThrow(() -> new HistoryProblem(404, "Lote de importação não encontrado."));
        var items = jdbc.query("""
                SELECT * FROM import_item WHERE batch_id = ? ORDER BY row_number LIMIT 25 OFFSET ?
                """, ImportRepository::item, id, (long) page * 25);
        return new Report(batch, items, page);
    }

    static Item item(ResultSet rs, int n) throws SQLException {
        return new Item(rs.getInt("row_number"), rs.getString("original_title"), rs.getString("search_title"),
                rs.getString("original_date_text"), rs.getObject("observed_date", java.time.LocalDate.class),
                State.valueOf(rs.getString("state")), rs.getString("reason"), rs.getObject("id", UUID.class),
                rs.getLong("version"), rs.getObject("source_record_id", UUID.class));
    }

    private static Batch batch(ResultSet rs, int n) throws SQLException {
        return new Batch(rs.getObject("id", UUID.class), rs.getString("source_scope"), rs.getString("format_version"),
                rs.getString("parser_version"), rs.getTimestamp("created_at").toInstant(),
                rs.getLong("total"), rs.getLong("waiting"), rs.getLong("rejected"), rs.getString("state"), rs.getString("last_error"),
                rs.getLong("added"), rs.getLong("linked"), rs.getLong("duplicates"), rs.getLong("ignored"), rs.getLong("pending"));
    }
}
