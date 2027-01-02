package com.mayezer.streaminghistory.portability;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.ObjectNode;

import com.mayezer.streaminghistory.catalog.CatalogData.ProductionCountries;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.recommendations.RecommendationEligibility;
import static com.mayezer.streaminghistory.portability.PortableData.*;

@Service
public class DataService {
    private final JdbcTemplate jdbc;
    static final List<String> ALL_TABLES = java.util.stream.Stream.concat(TABLES.stream().map(Table::name),
            java.util.stream.Stream.of("film_trailer", "film_synopsis", "catalog_ingestion_run", "catalog_ingestion_item", "poster_asset", "film_poster", "candidate_pool", "candidate_refresh", "watch_availability", "recommendation_model", "recommendation_learning", "recommendation_preference")).sorted().toList();
    static final String RESTORE_LOCK = "LOCK TABLE " + String.join(", ", ALL_TABLES) + " IN EXCLUSIVE MODE NOWAIT";

    public DataService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private record Selection(List<String> ids, Scope scope) {}

    private Selection select() {
        var ids = new ArrayList<String>();
        var decisions = jdbc.query("""
                SELECT films.external_id, c.document->'productionCountries' AS countries
                FROM (SELECT external_id FROM movie_external_identity UNION SELECT external_id FROM recommendation_interest) films
                LEFT JOIN catalog_metadata c USING (external_id)
                """, (rs, n) -> {
            String json = rs.getString("countries");
            var decision = RecommendationEligibility.country(json == null ? null : JSON.readValue(json, ProductionCountries.class));
            if (decision == RecommendationEligibility.ELIGIBLE) ids.add(rs.getString("external_id"));
            return decision;
        });
        long excluded = decisions.stream().filter(d -> d == RecommendationEligibility.EXCLUDED_PRODUCTION_COUNTRY).count();
        long unlinked = jdbc.queryForObject("""
                SELECT count(*) FROM movie m WHERE NOT EXISTS (SELECT 1 FROM movie_external_identity e WHERE e.movie_id = m.id)
                """, Long.class);
        return new Selection(ids, new Scope(true, ids.size(), excluded, decisions.size() - ids.size() - excluded + unlinked));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Scope scope() { return select().scope(); }

    // Build the retained graph from current links, including commands for corrected viewings.
    private static final String GRAPH = """
            WITH allowed AS (SELECT unnest(?::text[]) AS external_id),
            movies AS (SELECT movie_id FROM movie_external_identity JOIN allowed USING (external_id)),
            events AS (SELECT * FROM viewing_event WHERE movie_id IN (SELECT movie_id FROM movies)),
            receipts AS (SELECT * FROM source_record WHERE viewing_event_id IN (SELECT id FROM events)),
            items AS (SELECT * FROM import_item WHERE source_record_id IN (SELECT id FROM receipts))
            """;

    private static String rows(Table table) {
        return switch (table.name()) {
            case "movie" -> "movie WHERE id IN (SELECT movie_id FROM movies)";
            case "personal_rating", "recommendation_feedback", "movie_external_identity" ->
                    table.name() + " WHERE movie_id IN (SELECT movie_id FROM movies)";
            case "catalog_metadata", "recommendation_interest" ->
                    table.name() + " WHERE external_id IN (SELECT external_id FROM allowed)";
            case "viewing_event" -> "events";
            case "viewing_command" -> """
                    (SELECT c.command_id, c.viewing_event_id, coalesce(v.movie_id, c.movie_id) AS movie_id
                     FROM viewing_command c LEFT JOIN viewing_event v ON v.id = c.viewing_event_id) commands
                    WHERE movie_id IN (SELECT movie_id FROM movies)""";
            case "platform" -> "platform WHERE id IN (SELECT platform_id FROM events)";
            case "source_record" -> "receipts";
            case "import_scope" -> "import_scope WHERE code IN (SELECT source_scope FROM receipts)";
            // A partial batch cannot certify the original upload or expose its errors and raw titles.
            case "import_batch" -> """
                    (SELECT id, source, source_scope, format_version, 'filtered-v2' AS parser_version,
                            encode(sha256(convert_to('filtered-v2:' || id::text, 'UTF8')), 'hex') AS file_sha256,
                            'COMPLETED' AS state, created_at, NULL::text AS last_error, 'netflix-original/1' AS normalization_version
                     FROM import_batch WHERE id IN (SELECT batch_id FROM items)) batches""";
            case "import_item" -> """
                    (SELECT i.id, i.batch_id, 1 + row_number() OVER (PARTITION BY batch_id ORDER BY row_number) AS row_number,
                            left(m.user_title, 500) AS original_title, left(m.user_title, 500) AS search_title,
                            i.observed_date::text AS original_date_text, i.observed_date, i.time_precision, i.completion,
                            i.state, NULL::text AS reason, i.version, i.source_record_id
                     FROM items i JOIN receipts r ON r.id = i.source_record_id JOIN events v ON v.id = r.viewing_event_id
                     JOIN movie_catalog_display m ON m.id = v.movie_id) retained_items""";
            default -> throw new IllegalArgumentException(table.name());
        };
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public byte[] export() {
        var root = JSON.createObjectNode();
        var selection = select();
        root.put("format", FORMAT);
        root.set("scope", JSON.valueToTree(selection.scope()));
        root.set("preferences", JSON.readTree(jdbc.queryForObject(
                "SELECT profile::text FROM recommendation_preference WHERE singleton", String.class)));
        String version = DataService.class.getPackage().getImplementationVersion();
        root.put("application_version", version == null ? "0.1.0-SNAPSHOT" : version);
        root.put("schema_version", SCHEMA); root.put("exported_at", Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS).toString());
        var counts = root.putObject("counts"); var data = root.putObject("data");
        var ids = selection.ids().toArray(String[]::new);
        for (var table : TABLES) {
            String sql = GRAPH + "SELECT row_to_json(exported)::text FROM (SELECT " + String.join(", ", table.names())
                    + " FROM " + rows(table) + " ORDER BY " + table.key().replace(" ", ", ") + " LIMIT 100001) exported";
            var rows = data.putArray(table.name());
            jdbc.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) rs -> rows.add(JSON.readTree(rs.getString(1))),
                    (Object) ids);
            if (rows.size() > 100_000)
                throw new HistoryProblem(422, "A exportação excede 100 mil registros por coleção. Use o backup completo PostgreSQL.");
            counts.put(table.name(), rows.size());
        }
        byte[] bytes = JSON.writeValueAsBytes(root);
        if (bytes.length > MAX_BYTES)
            throw new HistoryProblem(422, "A exportação excede o limite portátil. Use o backup completo PostgreSQL.");
        PortableData.read(bytes);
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
            String predicate = switch (table) {
                case "recommendation_learning" -> " WHERE enabled";
                case "recommendation_preference" -> " WHERE revision <> 0 OR profile <> '"
                        + JSON.writeValueAsString(com.mayezer.streaminghistory.recommendations.GenreProfile.INITIAL) + "'::jsonb";
                default -> "";
            };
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
            if (root.has("preferences")) jdbc.update("UPDATE recommendation_preference SET profile = ?::jsonb, revision = revision + 1 WHERE singleton",
                    JSON.writeValueAsString(root.path("preferences")));
        } catch (DataIntegrityViolationException invalid) {
            throw new HistoryProblem(422, "A exportação viola as regras do banco. Nenhum registro foi restaurado.");
        }
    }
}
