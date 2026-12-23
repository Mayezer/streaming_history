package com.mayezer.streaminghistory.portability;

import java.time.Instant;
import java.util.List;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.ObjectNode;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.portability.PortableData.*;

@Service
public class DataService {
    private final JdbcTemplate jdbc;
    static final List<String> ALL_TABLES = java.util.stream.Stream.concat(TABLES.stream().map(Table::name),
            java.util.stream.Stream.of("candidate_pool", "candidate_refresh", "watch_availability", "recommendation_model", "recommendation_learning")).sorted().toList();
    static final String RESTORE_LOCK = "LOCK TABLE " + String.join(", ", ALL_TABLES) + " IN EXCLUSIVE MODE NOWAIT";

    public DataService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public byte[] export() {
        var root = JSON.createObjectNode();
        root.put("format", FORMAT);
        String version = DataService.class.getPackage().getImplementationVersion();
        root.put("application_version", version == null ? "0.1.0-SNAPSHOT" : version);
        root.put("schema_version", SCHEMA); root.put("exported_at", Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS).toString());
        var counts = root.putObject("counts"); var data = root.putObject("data");
        for (var table : TABLES) {
            String filter = table.name().equals("catalog_metadata") ? " WHERE external_id IN (SELECT external_id FROM movie_external_identity UNION SELECT external_id FROM recommendation_interest)" : "";
            if (jdbc.queryForObject("SELECT count(*) FROM " + table.name() + filter, Long.class) > 100_000)
                throw new HistoryProblem(422, "A exportação excede 100 mil registros por coleção. Use o backup completo PostgreSQL.");
            String sql = "SELECT row_to_json(exported)::text FROM (SELECT " + String.join(", ", table.names())
                    + " FROM " + table.name() + filter + " ORDER BY " + table.key().replace(" ", ", ") + ") exported";
            var rows = data.putArray(table.name());
            jdbc.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) rs -> rows.add(JSON.readTree(rs.getString(1))));
            counts.put(table.name(), rows.size());
        }
        byte[] bytes = JSON.writeValueAsBytes(root);
        if (bytes.length > MAX_BYTES || TABLES.stream().anyMatch(t -> data.path(t.name()).size() > 100_000))
            throw new HistoryProblem(422, "A exportação excede o limite portátil. Use o backup completo PostgreSQL.");
        return bytes;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void restore(byte[] bytes) {
        ObjectNode root = PortableData.read(bytes);
        // Locks nativos cobrem também escritores existentes, workers e SQL administrativo.
        try { jdbc.execute(RESTORE_LOCK); }
        catch (DataAccessException failure) {
            if (failure.getMostSpecificCause() instanceof java.sql.SQLException sql && "55P03".equals(sql.getSQLState()))
                throw new HistoryProblem(409, "Banco ocupado. Aguarde as operações em andamento e tente novamente.");
            throw failure;
        }
        for (String table : ALL_TABLES) {
            String predicate = table.equals("recommendation_learning") ? " WHERE enabled" : "";
            if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM " + table + predicate + ")", Boolean.class)))
                throw new HistoryProblem(409, "O destino não está vazio. Use uma instalação separada, sem dados, cache ou aprendizado habilitado.");
        }
        var data = root.path("data");
        for (var batch : data.path("import_batch")) if (batch.path("state").asText().equals("PROCESSING"))
            ((ObjectNode) batch).put("state", "INTERRUPTED");
        try {
            for (var table : TABLES) {
                String columns = String.join(", ", table.names());
                int inserted = jdbc.update("INSERT INTO " + table.name() + " (" + columns + ") SELECT " + columns
                        + " FROM jsonb_populate_recordset(NULL::" + table.name() + ", ?::jsonb)", JSON.writeValueAsString(data.path(table.name())));
                if (inserted != data.path(table.name()).size()) throw new IllegalStateException("Contagem de restauração divergente.");
            }
        } catch (DataIntegrityViolationException invalid) {
            throw new HistoryProblem(422, "A exportação viola as regras do banco. Nenhum registro foi restaurado.");
        }
    }
}
