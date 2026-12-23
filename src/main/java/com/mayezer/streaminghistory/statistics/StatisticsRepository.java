package com.mayezer.streaminghistory.statistics;

import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import static com.mayezer.streaminghistory.statistics.StatisticsData.*;

@Repository
public class StatisticsRepository {
    private final JdbcTemplate jdbc;
    public StatisticsRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Report report(Filter filter) {
        List<Object> args = new ArrayList<>();
        String where = " WHERE true";
        if (filter.from() != null) { where += " AND observed_date >= ?"; args.add(filter.from()); }
        if (filter.to() != null) { where += " AND observed_date <= ?"; args.add(filter.to()); }
        String selected = "WITH selected AS (SELECT movie_id, count(*) AS viewings FROM viewing_event"
                + where + " GROUP BY movie_id) ";

        var summary = jdbc.queryForObject(selected + """
                SELECT count(*) AS films, coalesce(sum(s.viewings), 0) AS viewings,
                    count(r.movie_id) AS rated_films, avg(r.score_tenths) / 10 AS average_rating,
                    (SELECT count(*) FROM viewing_event WHERE observed_date IS NULL) AS undated_viewings
                FROM selected s LEFT JOIN personal_rating r ON r.movie_id = s.movie_id
                """, (rs, n) -> new Summary(rs.getLong("films"), rs.getLong("viewings"), rs.getLong("rated_films"),
                        rs.getBigDecimal("average_rating"), rs.getLong("undated_viewings")), args.toArray());

        var periods = jdbc.query("""
                SELECT extract(year FROM observed_date)::integer AS year,
                    count(DISTINCT movie_id) AS films, count(*) AS viewings FROM viewing_event
                """ + where + " AND observed_date IS NOT NULL GROUP BY year ORDER BY year DESC",
                (rs, n) -> new Period(rs.getInt("year"), rs.getLong("films"), rs.getLong("viewings")), args.toArray());

        var genres = jdbc.query(selected + """
                SELECT g.id, min(g.label) AS label, count(*) AS films, sum(s.viewings) AS viewings
                FROM selected s
                LEFT JOIN movie_external_identity e ON e.movie_id = s.movie_id AND e.provider = 'WIKIDATA'
                LEFT JOIN catalog_metadata c ON c.provider = e.provider AND c.external_id = e.external_id
                LEFT JOIN LATERAL (
                    SELECT item->>'id' AS id, min(item->>'label') AS label
                    FROM jsonb_array_elements(coalesce(c.document->'genres', '[]'::jsonb)) item
                    GROUP BY item->>'id'
                ) g ON true
                GROUP BY g.id ORDER BY viewings DESC, g.id NULLS LAST
                """, (rs, n) -> new Genre(rs.getString("id"), rs.getString("label"), rs.getLong("films"), rs.getLong("viewings")),
                args.toArray());
        return new Report(summary, periods, genres, java.time.Instant.now());
    }
}
