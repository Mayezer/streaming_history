package com.mayezer.streaminghistory.catalog;

import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;

@Repository
public class CatalogRepository {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    public CatalogRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<Snapshot> snapshot(String id) {
        return jdbc.query("SELECT * FROM catalog_metadata WHERE provider = 'WIKIDATA' AND external_id = ?",
                (rs, n) -> new Snapshot(JSON.readValue(rs.getString("document"), Film.class),
                        rs.getTimestamp("fetched_at").toInstant(), rs.getTimestamp("expires_at").toInstant()), id)
                .stream().findFirst();
    }
    public void save(Snapshot snapshot) {
        jdbc.update("""
                INSERT INTO catalog_metadata(provider, external_id, document, fetched_at, expires_at)
                VALUES ('WIKIDATA', ?, CAST(? AS jsonb), ?, ?)
                ON CONFLICT (provider, external_id) DO UPDATE SET document = EXCLUDED.document,
                    fetched_at = EXCLUDED.fetched_at, expires_at = EXCLUDED.expires_at
                WHERE EXCLUDED.fetched_at >= catalog_metadata.fetched_at
                    AND (EXCLUDED.document->>'revision')::bigint >= (catalog_metadata.document->>'revision')::bigint
                """, snapshot.film().id(), JSON.writeValueAsString(snapshot.film()),
                Timestamp.from(snapshot.fetchedAt()), Timestamp.from(snapshot.expiresAt()));
    }
    public Optional<String> externalId(UUID movieId) {
        return jdbc.query("SELECT external_id FROM movie_external_identity WHERE movie_id = ? AND provider = 'WIKIDATA'",
                (rs, n) -> rs.getString(1), movieId).stream().findFirst();
    }
    public Optional<UUID> localId(String externalId) {
        return jdbc.query("SELECT movie_id FROM movie_external_identity WHERE provider = 'WIKIDATA' AND external_id = ?",
                (rs, n) -> rs.getObject(1, UUID.class), externalId).stream().findFirst();
    }

    @Transactional
    public UUID associate(String externalId, UUID target) {
        return associate(externalId, target, null);
    }

    @Transactional
    public UUID associateReviewed(String externalId, UUID target, long revision) {
        return associate(externalId, target, revision);
    }

    private UUID associate(String externalId, UUID target, Long revision) {
        // Serializa a mesma identidade inclusive quando ainda não existe linha para bloquear.
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "WIKIDATA:" + externalId);
        if (revision != null) {
            var versions = jdbc.queryForList("""
                    SELECT (document->>'revision')::bigint FROM catalog_metadata
                    WHERE provider = 'WIKIDATA' AND external_id = ? FOR UPDATE
                    """, Long.class, externalId);
            if (versions.isEmpty() || !revision.equals(versions.getFirst()))
                throw new HistoryProblem(409, "Os metadados mudaram ou não estão mais disponíveis. Recarregue e confira a identidade e a revisão antes de confirmar.");
        }
        var existing = localId(externalId);
        if (existing.isPresent()) {
            if (target != null && !target.equals(existing.get())) conflict();
            return existing.get();
        }
        UUID local = target == null ? UUID.randomUUID() : target;
        if (target == null) jdbc.update("INSERT INTO movie(id) VALUES (?)", local);
        else {
            var rows = jdbc.queryForList("SELECT id FROM movie WHERE id = ? FOR UPDATE", target);
            if (rows.isEmpty()) throw new HistoryProblem(404, "Filme local não encontrado.");
            if (externalId(target).isPresent()) conflict();
        }
        jdbc.update("""
                INSERT INTO movie_external_identity(movie_id, provider, media_type, external_id)
                VALUES (?, 'WIKIDATA', 'MOVIE', ?)
                """, local, externalId);
        return local;
    }
    private static void conflict() {
        throw new HistoryProblem(409, "Esta identidade já está associada a outro filme. Nenhuma obra ou visualização foi unida. Recarregue para conferir.");
    }
}
