package com.mayezer.streaminghistory.history;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import static com.mayezer.streaminghistory.history.HistoryData.*;

@Repository
public class HistoryRepository {
    private final JdbcTemplate jdbc;

    public HistoryRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private static final RowMapper<Movie> MOVIE = (rs, n) -> new Movie(rs.getObject("id", UUID.class),
            rs.getString("user_title"), rs.getObject("user_year", Integer.class));
    private static final RowMapper<Summary> SUMMARY = (rs, n) -> new Summary(rs.getObject("id", UUID.class),
            rs.getString("user_title"), rs.getObject("user_year", Integer.class), rs.getLong("total"),
            rs.getObject("last_date", LocalDate.class), rs.getObject("score_tenths", Integer.class));
    private static final String VIEWING_SQL = """
            SELECT v.*, p.display_name AS platform FROM viewing_event v
            LEFT JOIN platform p ON p.id = v.platform_id
            """;

    private static Viewing viewing(ResultSet rs, int n) throws SQLException {
        Timestamp instant = rs.getTimestamp("occurred_at");
        return new Viewing(rs.getObject("id", UUID.class), rs.getObject("movie_id", UUID.class),
                rs.getObject("command_id", UUID.class), rs.getObject("observed_date", LocalDate.class),
                rs.getObject("local_time", LocalTime.class), rs.getObject("utc_offset_minutes", Integer.class),
                rs.getString("zone_id"), instant == null ? null : instant.toInstant(),
                Precision.valueOf(rs.getString("time_precision")), rs.getString("platform"),
                Completion.valueOf(rs.getString("completion")), rs.getString("origin"), rs.getLong("version"));
    }

    public Optional<Movie> movie(UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM " + (lock ? "movie" : "movie_catalog_display") + " WHERE id = ?" + (lock ? " FOR UPDATE" : ""), MOVIE, id)
                .stream().findFirst();
    }

    public void insertMovie(Movie movie) {
        jdbc.update("INSERT INTO movie (id, user_title, user_year) VALUES (?, ?, ?)",
                movie.id(), movie.title(), movie.year());
    }

    public boolean insertMovieIfAbsent(Movie movie) {
        return jdbc.update("INSERT INTO movie (id, user_title, user_year) VALUES (?, ?, ?) ON CONFLICT (id) DO NOTHING",
                movie.id(), movie.title(), movie.year()) == 1;
    }

    public Page<Movie> search(String title, Integer year, int page) {
        String where = " FROM movie_catalog_display WHERE position(lower(?) IN lower(coalesce(user_title, ''))) > 0"
                + (year == null ? "" : " AND user_year = ?");
        Object[] args = year == null ? new Object[]{title} : new Object[]{title, year};
        long total = jdbc.queryForObject("SELECT count(*)" + where, Long.class, args);
        Object[] paged = year == null ? new Object[]{title, (long) page * 25}
                : new Object[]{title, year, (long) page * 25};
        return new Page<>(jdbc.query("SELECT *" + where + " ORDER BY lower(user_title), id LIMIT 25 OFFSET ?",
                MOVIE, paged), page, total);
    }

    public Page<Summary> history(Filter filter, Integer minRating, Integer maxRating) {
        String platform = filter.platform() == null || filter.platform().isBlank() ? null
                : filter.platform().strip().toLowerCase(java.util.Locale.ROOT);
        String genre = filter.genre() == null || filter.genre().isBlank() ? null : filter.genre().strip();
        String director = filter.director() == null || filter.director().isBlank() ? null : filter.director().strip();
        String title = filter.title() == null ? "" : filter.title().strip();
        List<Object> parameters = new ArrayList<>();
        // Só os filtros ativos entram no SQL: predicados opcionais com NULL degradam o plano preparado.
        String events = " FROM viewing_event v"
                + (platform == null ? "" : " JOIN platform p ON p.id = v.platform_id") + " WHERE true";
        if (filter.from() != null) { events += " AND v.observed_date >= ?"; parameters.add(filter.from()); }
        if (filter.to() != null) { events += " AND v.observed_date <= ?"; parameters.add(filter.to()); }
        if (platform != null) { events += " AND p.slug = ?"; parameters.add(platform); }
        events += " GROUP BY v.movie_id HAVING true";
        if (filter.minCount() != null) { events += " AND count(*) >= ?"; parameters.add(filter.minCount()); }
        if (filter.maxCount() != null) { events += " AND count(*) <= ?"; parameters.add(filter.maxCount()); }
        String base = "FROM movie_catalog_display m JOIN (SELECT v.movie_id, count(*) AS total, "
                + "max(v.observed_date) AS last_date" + events + ") v ON v.movie_id = m.id "
                + "LEFT JOIN personal_rating r ON r.movie_id = m.id ";
        if (genre != null || director != null) {
            base += "JOIN movie_external_identity e ON e.movie_id = m.id AND e.provider = 'WIKIDATA' "
                    + "JOIN catalog_metadata c ON c.provider = e.provider AND c.external_id = e.external_id ";
        }
        base += "WHERE true";
        if (!title.isEmpty()) {
            base += " AND position(lower(?) IN lower(coalesce(m.user_title, ''))) > 0";
            parameters.add(title);
        }
        if (minRating != null) { base += " AND r.score_tenths >= ?"; parameters.add(minRating); }
        if (maxRating != null) { base += " AND r.score_tenths <= ?"; parameters.add(maxRating); }
        if (Boolean.TRUE.equals(filter.unrated())) base += " AND r.movie_id IS NULL";
        if (genre != null) {
            base += " AND c.document->'genres' @> jsonb_build_array(jsonb_build_object('id', CAST(? AS text)))";
            parameters.add(genre);
        }
        if (director != null) {
            base += " AND c.document->'directors' @> jsonb_build_array(jsonb_build_object('id', CAST(? AS text)))";
            parameters.add(director);
        }
        Object[] args = parameters.toArray();
        long total = jdbc.queryForObject("SELECT count(*) " + base, Long.class, args);
        String order = switch (filter.sortOrder()) {
            case "title" -> "lower(m.user_title) ASC";
            case "count" -> "total DESC";
            default -> "last_date DESC NULLS LAST";
        };
        Object[] paged = java.util.Arrays.copyOf(args, args.length + 1);
        paged[args.length] = (long) filter.pageNumber() * 25;
        List<Summary> rows = jdbc.query("SELECT m.id, m.user_title, m.user_year, v.total, "
                + "v.last_date, r.score_tenths " + base + " ORDER BY " + order
                + ", m.id LIMIT 25 OFFSET ?", SUMMARY, paged);
        return new Page<>(rows, filter.pageNumber(), total);
    }

    public Summary summary(UUID movieId) {
        return jdbc.queryForObject("""
                SELECT m.id, m.user_title, m.user_year, count(v.id) AS total, max(v.observed_date) AS last_date, r.score_tenths
                FROM movie_catalog_display m LEFT JOIN viewing_event v ON v.movie_id = m.id
                LEFT JOIN personal_rating r ON r.movie_id = m.id WHERE m.id = ? GROUP BY m.id, m.user_title, m.user_year, r.score_tenths
                """, SUMMARY, movieId);
    }

    public Page<Viewing> viewings(UUID movieId, int page) {
        long total = jdbc.queryForObject("SELECT count(*) FROM viewing_event WHERE movie_id = ?", Long.class, movieId);
        return new Page<>(jdbc.query(VIEWING_SQL + " WHERE v.movie_id = ? ORDER BY v.observed_date DESC NULLS LAST, v.id LIMIT 25 OFFSET ?",
                HistoryRepository::viewing, movieId, (long) page * 25), page, total);
    }

    public Optional<Viewing> viewing(UUID id) {
        return jdbc.query(VIEWING_SQL + " WHERE v.id = ?", HistoryRepository::viewing, id).stream().findFirst();
    }

    public Optional<UUID> command(UUID commandId) {
        return jdbc.query("SELECT viewing_event_id FROM viewing_command WHERE command_id = ?",
                (rs, n) -> rs.getObject(1, UUID.class), commandId).stream().findFirst();
    }

    public boolean reserveCommand(UUID commandId, UUID eventId, UUID movieId) {
        return jdbc.update("""
                INSERT INTO viewing_command(command_id, viewing_event_id, movie_id) VALUES (?, ?, ?)
                ON CONFLICT (command_id) DO NOTHING
                """, commandId, eventId, movieId) == 1;
    }

    public boolean sameDay(UUID movieId, LocalDate date, UUID except) {
        return jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM viewing_event WHERE movie_id = ? AND observed_date IS NOT DISTINCT FROM ?
                    AND (CAST(? AS uuid) IS NULL OR id <> ?))
                """, Boolean.class, movieId, date, except, except);
    }

    private UUID platform(String name) {
        if (name == null) return null;
        String slug = name.toLowerCase(java.util.Locale.ROOT);
        jdbc.update("INSERT INTO platform (id, slug, display_name) VALUES (?, ?, ?) ON CONFLICT (slug) DO NOTHING",
                UUID.randomUUID(), slug, name);
        return jdbc.queryForObject("SELECT id FROM platform WHERE slug = ?", UUID.class, slug);
    }

    public void insert(Viewing viewing) {
        jdbc.update("""
                INSERT INTO viewing_event (id, movie_id, command_id, observed_date, local_time,
                    utc_offset_minutes, zone_id, occurred_at, time_precision, platform_id, completion, origin)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'MANUAL')
                """, viewing.id(), viewing.movieId(), viewing.commandId(), viewing.observedDate(),
                viewing.localTime(), viewing.utcOffsetMinutes(), viewing.zoneId(),
                viewing.occurredAt() == null ? null : Timestamp.from(viewing.occurredAt()),
                viewing.timePrecision().name(), platform(viewing.platform()), viewing.completion().name());
    }

    public int update(Viewing viewing) {
        return jdbc.update("""
                UPDATE viewing_event SET observed_date = ?, local_time = ?, utc_offset_minutes = ?, zone_id = ?,
                    occurred_at = ?, time_precision = ?, platform_id = ?, completion = ?,
                    version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = ? AND version = ?
                """, viewing.observedDate(), viewing.localTime(), viewing.utcOffsetMinutes(), viewing.zoneId(),
                viewing.occurredAt() == null ? null : Timestamp.from(viewing.occurredAt()),
                viewing.timePrecision().name(), platform(viewing.platform()), viewing.completion().name(),
                viewing.id(), viewing.version());
    }

    public int delete(UUID id, long version) {
        return jdbc.update("DELETE FROM viewing_event WHERE id = ? AND version = ?", id, version);
    }
}
