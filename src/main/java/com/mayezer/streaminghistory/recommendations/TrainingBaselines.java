package com.mayezer.streaminghistory.recommendations;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.mayezer.streaminghistory.catalog.CatalogData.*;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static com.mayezer.streaminghistory.recommendations.TrainingDataset.*;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.StreamReadFeature;

public final class TrainingBaselines {
    private TrainingBaselines() {}
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    public record Score(String externalId, double score) {}
    public record Prepared(String format, Dataset dataset, List<Score> contentV3, List<Score> declaredGenres, List<String> general) {}

    static Prepared prepare(Dataset data) {
        var inputs = data.inputs();
        require(inputs.preferences() != null);
        Set<java.util.UUID> movies = new HashSet<>();
        Set<String> identities = new HashSet<>();
        for (var p : inputs.personal()) {
            require(p.movieId() != null && movies.add(p.movieId()));
            require(validId(p.externalId()) && identities.add(p.externalId()));
            require(p.scoreTenths() == null || p.scoreTenths() >= 0 && p.scoreTenths() <= 100);
        }
        identities.clear();
        for (var m : inputs.catalog()) {
            require(validId(m.externalId()) && identities.add(m.externalId()) && m.revision() >= 0);
            require(m.genres().stream().allMatch(TrainingBaselines::validId)
                    && m.directors().stream().allMatch(TrainingBaselines::validId));
        }
        require(inputs.poolIds().stream().allMatch(TrainingBaselines::validId) && inputs.unresolvedImports() >= 0);
        var omitted = inputs.omissions();
        require(omitted != null);
        require(omitted.excluded() >= 0 && omitted.pending() >= 0 && omitted.ratedWithoutIdentity() >= 0
                && omitted.ratedWithoutMetadata() >= 0 && omitted.ratedWithoutIdentity() <= omitted.pending() - omitted.ratedWithoutMetadata());
        require(TrainingDataset.prepare(inputs, data.generatedAt()).equals(data));
        if (data.blocked()) throw new IllegalArgumentException("Treino bloqueado: consulte a cobertura e os recortes do snapshot.");

        var metadata = inputs.catalog().stream().collect(Collectors.toMap(Metadata::externalId, Function.identity()));
        var training = Set.copyOf(data.split().train());
        var evidence = inputs.personal().stream().filter(p -> p.externalId() != null && training.contains(p.externalId()))
                .map(p -> new Evidence(p.movieId(), film(metadata.get(p.externalId())), p.scoreTenths(), p.dates())).toList();
        var excluded = inputs.personal().stream().filter(p -> p.scoreTenths() != null || !p.dates().isEmpty() || p.notInterested())
                .map(Personal::externalId).collect(Collectors.toSet());
        var candidates = inputs.poolIds().stream().filter(id -> metadata.containsKey(id) && !excluded.contains(id))
                .map(metadata::get).map(m -> new Candidate(new Snapshot(film(m), m.fetchedAt(), m.expiresAt()), null, 0)).toList();
        var pool = new Pool(candidates, candidates.size(), inputs.unresolvedImports(), null, data.generatedAt());
        var scores = DirectorDiversity.apply(ContentRanking.rank(pool, evidence, inputs.preferences())).items().stream()
                .map(s -> new Score(s.candidate().snapshot().film().id(), s.score())).toList();
        var general = DirectorDiversity.apply(ContentRanking.rank(pool, List.of())).items().stream()
                .map(s -> s.candidate().snapshot().film().id()).toList();
        return new Prepared("recommender-experiment/v5", data, scores, DirectorDiversity.apply(ContentRanking.rank(pool, List.of(), inputs.preferences())).items().stream()
                .map(s -> new Score(s.candidate().snapshot().film().id(), s.score())).toList(), general);
    }

    private static boolean validId(String value) { return value != null && value.matches("Q[1-9][0-9]{0,18}"); }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Snapshot inválido, incompatível ou alterado; baixe novamente pelo aplicativo.");
    }
    private static Film film(Metadata m) {
        return new Film(m.externalId(), m.externalId(), null, m.confirmedYear(), null, null,
                m.genres().stream().map(id -> new Named(id, id)).toList(),
                m.directors().stream().map(id -> new Named(id, id)).toList(), m.revision(), m.productionCountries());
    }

    static void export(Path source, Path destination) throws java.io.IOException {
        byte[] raw;
        try (var input = Files.newInputStream(source)) { raw = input.readNBytes(20_000_001); }
        require(raw.length <= 20_000_000);
        var data = JSON.readValue(raw, Dataset.class);
        require(JSON.readTree(raw).equals(JSON.readTree(JSON.writeValueAsString(data))));
        String result = JSON.writeValueAsString(prepare(data));
        try (var output = Files.newByteChannel(destination, Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))) {
            var buffer = java.nio.charset.StandardCharsets.UTF_8.encode(result);
            while (buffer.hasRemaining()) output.write(buffer);
        }
    }

    public static void main(String[] args) {
        try {
            if (args.length != 2) throw new IllegalArgumentException("Informe snapshot JSON e novo arquivo privado de saída.");
            export(Path.of(args[0]), Path.of(args[1]));
            System.out.println("Snapshot validado e baselines exportadas. Nenhum modelo treinado ou ativado.");
        } catch (Exception failure) {
            System.err.println("Não foi possível preparar o experimento. Verifique formato, integridade, bloqueios e novo destino privado; nenhum arquivo existente é sobrescrito.");
            System.exit(1);
        }
    }
}
