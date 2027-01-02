package com.mayezer.streaminghistory.media;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Offline import of individually reviewed links; never starts a server, source lookup or trainer. */
public final class TrailerImport {
    private TrailerImport() {}
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    public record Entry(UUID movieId, String externalId, String filmTitle, Integer filmYear, TrailerRepository.Link link) {}
    public record Result(int validated, int applied) {}

    public static List<Entry> entries(byte[] bytes) {
        require(bytes.length <= 2_000_000);
        JsonNode root = JSON.readTree(bytes);
        require(root != null && root.isObject() && root.size() == 2 && root.path("format").asString("").equals("reviewed-youtube-trailers/v1")
                && root.path("entries").isArray() && root.path("entries").size() <= 1000);
        var result = new ArrayList<Entry>(); var movies = new HashSet<UUID>();
        var fields = Set.of("movieId", "externalId", "filmTitle", "filmYear", "videoId", "title", "channel", "language", "kind", "official", "checkedAt", "reviewed");
        for (JsonNode row : root.path("entries")) {
            require(row.isObject() && row.size() == fields.size() && row.propertyNames().stream().allMatch(fields::contains));
            require(row.path("reviewed").isBoolean() && row.path("reviewed").asBoolean());
            UUID movie = TrailerService.movieId(text(row, "movieId", 36)); require(movies.add(movie));
            String external = text(row, "externalId", 16); require(external.matches("Q[1-9][0-9]{0,14}"));
            Integer year = row.path("filmYear").isNull() ? null : row.path("filmYear").isIntegralNumber() && row.path("filmYear").canConvertToInt() ? row.path("filmYear").asInt() : -1;
            require(year == null || year >= 1 && year <= 9999);
            String video = text(row, "videoId", 11); require(video.matches("[A-Za-z0-9_-]{11}"));
            String language = text(row, "language", 3), kind = text(row, "kind", 7);
            require(List.of("pt", "en", "und").contains(language) && List.of("TRAILER", "TEASER").contains(kind));
            require(row.path("official").isNull() || row.path("official").isBoolean());
            Instant checked = Instant.parse(text(row, "checkedAt", 40));
            require(!checked.isBefore(Instant.parse("2005-01-01T00:00:00Z")) && !checked.isAfter(Instant.now().plusSeconds(60)));
            result.add(new Entry(movie, external, text(row, "filmTitle", 500), year,
                    new TrailerRepository.Link(video, text(row, "title", 500), text(row, "channel", 200), language, kind,
                            row.path("official").isNull() ? null : row.path("official").asBoolean(), checked)));
        }
        return List.copyOf(result);
    }

    public static Result run(JdbcTemplate jdbc, TransactionTemplate transaction, List<Entry> entries, boolean apply) {
        return transaction.execute(status -> {
            var repository = new TrailerRepository(jdbc);
            for (Entry entry : entries) {
                var matches = jdbc.queryForList("""
                        SELECT m.id FROM movie m JOIN personal_rating r ON r.movie_id = m.id
                        JOIN movie_external_identity e ON e.movie_id = m.id AND e.provider = 'WIKIDATA'
                        JOIN catalog_metadata c ON c.provider = e.provider AND c.external_id = e.external_id
                        WHERE m.id = ? AND e.external_id = ? AND c.document->>'title' = ?
                            AND (c.document->>'year')::integer IS NOT DISTINCT FROM ?::integer
                        FOR SHARE OF m, r, e, c
                        """, entry.movieId(), entry.externalId(), entry.filmTitle(), entry.filmYear());
                require(matches.size() == 1);
            }
            int applied = 0;
            if (apply) for (Entry entry : entries) applied += repository.save(entry.movieId(), entry.link());
            return new Result(entries.size(), applied);
        });
    }

    private static String text(JsonNode row, String name, int limit) {
        String value = row.path(name).isString() ? row.path(name).asString() : "";
        require(!value.isBlank() && value.length() <= limit && value.equals(value.strip()) && value.codePoints().noneMatch(Character::isISOControl));
        return value;
    }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Manifesto de trailers inválido ou identidade/avaliação alterada; nenhuma associação por título é permitida.");
    }
    public static void main(String[] args) {
        try {
            require(args.length == 1 || args.length == 2 && args[1].equals("--apply"));
            byte[] bytes;
            try (var input = Files.newInputStream(Path.of(args[0]))) { bytes = input.readNBytes(2_000_001); }
            var entries = entries(bytes);
            String url = System.getenv("DB_URL"), user = System.getenv("DB_USERNAME"), password = System.getenv("DB_PASSWORD");
            require(url != null && user != null && password != null);
            var source = new DriverManagerDataSource(url, user, password);
            var result = run(new JdbcTemplate(source), new TransactionTemplate(new DataSourceTransactionManager(source)), entries, args.length == 2);
            System.out.println(JSON.writeValueAsString(result));
        } catch (Exception invalid) {
            System.err.println("Não foi possível importar os trailers. Confira o manifesto revisado, o banco atualizado e as identidades avaliadas. Nenhuma alteração parcial foi aplicada.");
            System.exit(1);
        }
    }
}
