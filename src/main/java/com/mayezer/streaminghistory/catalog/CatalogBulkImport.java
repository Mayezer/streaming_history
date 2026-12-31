package com.mayezer.streaminghistory.catalog;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;

/** Procedimento explícito offline; não inicia servidor, scheduler ou treinamento. */
public final class CatalogBulkImport {
    private CatalogBulkImport() {}
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    public record Imported(String status, UUID movieId, String outcome, boolean added) {}
    public record Report(String manifestSha256, Map<String, Imported> results, boolean complete, Instant retryAt, Map<String, String> identities) {}

    static List<WikidataBulkClient.Match> matches(JsonNode manifest) {
        require("streaming-catalog-matches/v1".equals(manifest.path("format").asString(""))
                && "br".equals(manifest.path("country").asString(""))
                && "subscription".equals(manifest.path("modality").asString(""))
                && "MOVIE_OF_THE_NIGHT".equals(manifest.path("source").asString(""))
                && manifest.path("sourceComplete").isBoolean()
                && manifest.path("rows").isArray() && manifest.path("rows").size() <= 100_000);
        var found = new LinkedHashMap<String, WikidataBulkClient.Match>();
        var sources = new java.util.HashSet<String>();
        for (var row : manifest.path("rows")) {
            String sourceId = row.path("sourceId").asString("");
            require(sourceId.matches("[0-9]{1,20}") && sources.add(sourceId));
            String status = row.path("status").asString("");
            require(List.of("MATCHED", "NO_MATCH", "AMBIGUOUS", "NO_EXTERNAL_ID").contains(status));
            if (!status.equals("MATCHED")) continue;
            String id = row.path("wikidataId").asString("");
            String tmdb = row.path("tmdbId").isNull() ? null : row.path("tmdbId").asString(null);
            require(id.matches("Q[1-9][0-9]{0,14}") && tmdb != null && tmdb.matches("movie/[1-9][0-9]{0,14}"));
            var match = new WikidataBulkClient.Match(id, tmdb);
            var previous = found.putIfAbsent(id, match);
            require(previous == null || previous.equals(match));
        }
        return List.copyOf(found.values());
    }

    public static UUID importFilm(CatalogRepository repository, TransactionTemplate transaction, Film film) {
        return transaction.execute(status -> {
            Instant now = Instant.now();
            repository.save(new Snapshot(film, now, now.plus(Duration.ofHours(24))));
            return repository.associate(film.id(), null);
        });
    }

    public static Imported importCandidate(CatalogRepository repository, JdbcTemplate jdbc, TransactionTemplate transaction, Film film) {
        return transaction.execute(status -> {
            UUID id = importFilm(repository, transaction, film);
            Film saved = repository.snapshot(film.id()).orElseThrow().film();
            Integer year = jdbc.queryForObject("SELECT user_year FROM movie WHERE id = ?", Integer.class, id);
            return new Imported("IMPORTED", id, CatalogIngestionRepository.outcome(saved, year),
                    CatalogIngestionRepository.addCandidate(jdbc, saved));
        });
    }

    static void validateResume(Report previous, String fingerprint, Map<String, String> identities) {
        require(previous.results() != null && identities.keySet().containsAll(previous.results().keySet()));
        if (!fingerprint.equals(previous.manifestSha256())) {
            require(previous.identities() != null && identities.entrySet().containsAll(previous.identities().entrySet()));
        }
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Manifesto incompatível ou alterado; nenhum matching por título é permitido.");
    }

    private static byte[] read(Path path) throws java.io.IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(20_000_001);
            require(bytes.length <= 20_000_000);
            return bytes;
        }
    }

    private static void checkpoint(Path path, Report report) throws java.io.IOException {
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        if (!Files.exists(temporary)) Files.createFile(temporary,
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(temporary, JSON.writeValueAsString(report));
        Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    public static void main(String[] args) {
        try {
            require(args.length == 1);
            Path manifestPath = Path.of(args[0]);
            byte[] raw = read(manifestPath);
            var manifest = JSON.readTree(raw);
            var matches = matches(manifest);
            var identities = matches.stream().collect(java.util.stream.Collectors.toMap(WikidataBulkClient.Match::id, WikidataBulkClient.Match::tmdbId));
            String fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
            Path reportPath = manifestPath.resolveSibling("database-state.json");
            Map<String, Imported> results = new LinkedHashMap<>();
            if (Files.exists(reportPath)) {
                var previous = JSON.readValue(read(reportPath), Report.class);
                validateResume(previous, fingerprint, identities);
                results.putAll(previous.results());
                if (previous.retryAt() != null && previous.retryAt().isAfter(Instant.now())) {
                    throw new IllegalStateException("A fonte ainda está em pausa; retome após " + previous.retryAt());
                }
            }
            String password = System.getenv("DB_PASSWORD");
            require(password != null && !password.isBlank());
            var datasource = new DriverManagerDataSource(System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://127.0.0.1:5432/streaming_history"),
                    System.getenv().getOrDefault("DB_USERNAME", "streaming_history"), password);
            var jdbc = new JdbcTemplate(datasource);
            var repository = new CatalogRepository(jdbc);
            var transaction = new TransactionTemplate(new DataSourceTransactionManager(datasource));
            var client = new WikidataBulkClient();
            var pending = matches.stream().filter(m -> !results.containsKey(m.id()) || results.get(m.id()).outcome() == null
                    || results.get(m.id()).outcome().startsWith("PENDING")).toList();
            for (int start = 0; start < pending.size(); start += WikidataBulkClient.MAX_BATCH) {
                var batch = pending.subList(start, Math.min(start + WikidataBulkClient.MAX_BATCH, pending.size()));
                List<Film> films = null;
                for (int attempt = 0; attempt < 3 && films == null; attempt++) {
                    try { films = client.verifiedFilms(batch); }
                    catch (HistoryProblem problem) {
                        System.err.println(problem.getMessage());
                        if (problem.status() != 503 || attempt == 2) {
                            checkpoint(reportPath, new Report(fingerprint, results, false, client.retryAt(), identities));
                            throw problem;
                        }
                        long wait = Math.max(5_000, Duration.between(Instant.now(), client.retryAt()).toMillis());
                        System.out.println("Wikidata pediu pausa; aguardando " + (wait / 1000) + "s antes de continuar o mesmo lote.");
                        Thread.sleep(wait);
                    }
                }
                for (var match : batch) results.put(match.id(), new Imported("PENDING_WIKIDATA_IDENTITY_OR_TYPE", null, "PENDING_IDENTITY", false));
                for (var film : films) {
                    var imported = importCandidate(repository, jdbc, transaction, film);
                    var previous = results.get(film.id());
                    results.put(film.id(), new Imported(imported.status(), imported.movieId(), imported.outcome(),
                            imported.added() || previous != null && previous.added()));
                }
                checkpoint(reportPath, new Report(fingerprint, results, false, null, identities));
                long imported = results.values().stream().filter(r -> r.status().equals("IMPORTED")).count();
                System.out.println("Banco: " + imported + " obras cadastradas; " + results.size() + "/" + matches.size() + " identidades processadas.");
                Thread.sleep(15_000);
            }
            checkpoint(reportPath, new Report(fingerprint, results, true, null, identities));
            long unresolved = java.util.stream.StreamSupport.stream(manifest.path("rows").spliterator(), false)
                    .filter(row -> !row.path("status").asString("").equals("MATCHED")).count();
            System.out.println("Resumo: " + manifest.path("rows").size() + " recebidos; " + matches.size()
                    + " identidades únicas; " + unresolved + " identidades pendentes; "
                    + results.values().stream().filter(Imported::added).count() + " adicionados à descoberta.");
            results.values().stream().collect(java.util.stream.Collectors.groupingBy(Imported::outcome,
                    java.util.TreeMap::new, java.util.stream.Collectors.counting())).forEach((outcome, count) ->
                    System.out.println(outcome + ": " + count));
            System.out.println(manifest.path("sourceComplete").asBoolean()
                    ? "Catálogo recebido processado. Consulte as pendências no checkpoint privado; nenhuma nota ou visualização criada."
                    : "Páginas recebidas processadas; catálogo da fonte ainda parcial. Nenhuma nota ou visualização criada.");
        } catch (Exception failure) {
            System.err.println("Carga no banco interrompida. Resultados já confirmados permanecem válidos; retome com o mesmo manifesto. Verifique fonte, identidade, configuração e checkpoint privado.");
            System.exit(1);
        }
    }
}
