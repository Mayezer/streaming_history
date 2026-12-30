package com.mayezer.streaminghistory.recommendations;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.mayezer.streaminghistory.catalog.CatalogData.ProductionCountries;
import tools.jackson.databind.json.JsonMapper;

public final class TrainingDataset {
    private TrainingDataset() {}
    private static final JsonMapper JSON = JsonMapper.builder().build();
    public static final String FORMAT = "recommender-dataset/v5";
    public static final String PROTOCOL = "film-split-v1";

    public record Personal(UUID movieId, String externalId, Integer scoreTenths, Instant ratingUpdatedAt,
            List<LocalDate> dates, boolean notInterested) {}
    public record Metadata(String externalId, long revision, Instant fetchedAt, Instant expiresAt,
            List<String> genres, List<String> directors, Integer confirmedYear, ProductionCountries productionCountries) {
        boolean hasFeatures() { return !genres.isEmpty(); }
    }
    public record Omissions(long excluded, long pending, long ratedWithoutIdentity, long ratedWithoutMetadata) {}
    public record Inputs(List<Personal> personal, List<Metadata> catalog, List<String> poolIds, long unresolvedImports,
            Omissions omissions, GenreProfile preferences) {
        public Inputs(List<Personal> personal, List<Metadata> catalog, List<String> poolIds, long unresolvedImports, Omissions omissions) {
            this(personal, catalog, poolIds, unresolvedImports, omissions, GenreProfile.INITIAL);
        }
        public Inputs(List<Personal> personal, List<Metadata> catalog, List<String> poolIds, long unresolvedImports) {
            this(personal, catalog, poolIds, unresolvedImports, new Omissions(0, 0, 0, 0), GenreProfile.INITIAL);
        }
    }
    public record Split(List<String> train, List<String> validation, List<String> test) {}
    public record Coverage(int personalMovies, long rated, long zeroRatings, long unratedViewed,
            long ratedWithoutIdentity, long ratedWithoutMetadata, long ratedWithoutFeatures,
            long missingGenres, long missingTypes, long missingDirectors, long staleMetadata, int eligibleLabels,
            int poolMovies, long eligibleCandidates, Map<Integer, Long> ratingDistribution) {}
    public record Permission(String provider, String license, String policyUrl, String licenseUrl,
            LocalDate checkedOn, String personalUse, List<String> excludedSources) {}
    public record Protocol(String version, String splitMethod, String features, String target,
            String preprocessing, String sampleWeight, String evaluation, List<String> limitations) {}
    public record Dataset(String format, Instant generatedAt, String snapshotSha256, Inputs inputs,
            Permission permission, Protocol protocol, Coverage coverage, Split split, List<String> blockers) {
        public boolean blocked() { return !blockers.isEmpty(); }
    }

    static Dataset prepare(Inputs source, Instant now) {
        var countries = source.catalog().stream().collect(Collectors.toMap(Metadata::externalId,
                m -> RecommendationEligibility.country(m.productionCountries())));
        var catalog = source.catalog().stream().filter(m -> countries.get(m.externalId()) == RecommendationEligibility.ELIGIBLE)
                .map(m -> new Metadata(m.externalId(), m.revision(),
                m.fetchedAt(), m.expiresAt(), m.genres().stream().distinct().sorted().toList(),
                m.directors().stream().distinct().sorted().toList(), m.confirmedYear(), m.productionCountries()))
                .sorted(Comparator.comparing(Metadata::externalId)).toList();
        var metadata = catalog.stream().collect(Collectors.toMap(Metadata::externalId, Function.identity()));
        var personal = source.personal().stream().filter(p -> metadata.containsKey(p.externalId()))
                .map(p -> new Personal(p.movieId(), p.externalId(), p.scoreTenths(), p.ratingUpdatedAt(),
                        p.dates().stream().sorted(Comparator.nullsFirst(Comparator.naturalOrder())).toList(), p.notInterested()))
                .sorted(Comparator.comparing(Personal::movieId)).toList();
        var poolIds = source.poolIds().stream().distinct().filter(id -> metadata.containsKey(id)
                && RecommendationEligibility.assess(metadata.get(id).confirmedYear(), null) == RecommendationEligibility.ELIGIBLE)
                .sorted().toList();
        // Revalidating a filtered snapshot must preserve its anonymous omission totals.
        var omitted = source.omissions();
        long blocked = countries.values().stream().filter(d -> d == RecommendationEligibility.EXCLUDED_PRODUCTION_COUNTRY).count();
        var unlinked = source.personal().stream().filter(p -> !countries.containsKey(p.externalId())).toList();
        var omissions = new Omissions(omitted.excluded() + blocked,
                omitted.pending() + countries.size() - catalog.size() - blocked + unlinked.size(),
                omitted.ratedWithoutIdentity() + unlinked.stream().filter(p -> p.scoreTenths() != null && p.externalId() == null).count(),
                omitted.ratedWithoutMetadata() + unlinked.stream().filter(p -> p.scoreTenths() != null && p.externalId() != null).count());
        var inputs = new Inputs(personal, catalog, poolIds, source.unresolvedImports(), omissions, source.preferences());
        var rated = personal.stream().filter(p -> p.scoreTenths() != null).toList();
        var eligible = rated.stream().filter(p -> metadata.get(p.externalId()).hasFeatures()).toList();
        var ordered = eligible.stream().map(Personal::externalId)
                .sorted(Comparator.comparing(id -> sha256(PROTOCOL + ":" + id))).toList();
        int heldOut = ordered.size() < 3 ? 0 : Math.max(1, ordered.size() / 5);
        int trainEnd = ordered.size() - 2 * heldOut;
        var split = new Split(List.copyOf(ordered.subList(0, trainEnd)),
                List.copyOf(ordered.subList(trainEnd, trainEnd + heldOut)),
                List.copyOf(ordered.subList(trainEnd + heldOut, ordered.size())));
        var blockers = new ArrayList<String>();
        if (rated.isEmpty()) blockers.add("Nenhuma nota explícita: consumo e desinteresse não fornecem rótulos de satisfação.");
        if (eligible.isEmpty()) blockers.add("Nenhuma obra avaliada tem gênero ou tipo utilizável. A direção sozinha não basta.");
        if (split.train().isEmpty() || split.validation().isEmpty() || split.test().isEmpty()) {
            blockers.add("Não é possível manter treino, validação e teste não vazios e separados por obra.");
        }
        if (!split.train().isEmpty() && eligible.stream().filter(p -> split.train().contains(p.externalId()))
                .map(Personal::scoreTenths).distinct().count() < 2) {
            blockers.add("As notas do treino não variam; o experimento não sustenta aprender diferenças de preferência.");
        }
        var excluded = personal.stream().filter(p -> p.scoreTenths() != null || !p.dates().isEmpty() || p.notInterested())
                .map(Personal::externalId).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        var coverage = new Coverage(personal.size(), rated.size(), rated.stream().filter(p -> p.scoreTenths() == 0).count(),
                personal.stream().filter(p -> p.scoreTenths() == null && !p.dates().isEmpty()).count(),
                omissions.ratedWithoutIdentity(), omissions.ratedWithoutMetadata(), rated.size() - eligible.size(),
                catalog.stream().filter(m -> m.genres().stream().noneMatch(id -> PreferencePolicy.CURRENT.key(id).startsWith("genre:"))).count(),
                catalog.stream().filter(m -> m.genres().stream().noneMatch(id -> PreferencePolicy.CURRENT.key(id).startsWith("type:"))).count(),
                catalog.stream().filter(m -> m.directors().isEmpty()).count(),
                catalog.stream().filter(m -> !m.expiresAt().isAfter(now)).count(), eligible.size(), inputs.poolIds().size(),
                poolIds.stream().filter(id -> !excluded.contains(id)).count(),
                rated.stream().collect(Collectors.groupingBy(Personal::scoreTenths, TreeMap::new, Collectors.counting())));
        var permission = new Permission("WIKIDATA", "CC0-1.0", "https://www.wikidata.org/wiki/Wikidata:Licensing",
                "https://creativecommons.org/publicdomain/zero/1.0/", LocalDate.of(2026, 12, 21),
                "Dados pessoais apenas para preparação e experimento locais solicitados pelo titular; não publicar.",
                List.of("STREAMING_AVAILABILITY", "TMDB", "imagens", "artigos", "CSV bruto", "segredos"));
        var protocol = new Protocol(PROTOCOL,
                "Obras ordenadas por SHA-256 de film-split-v1:<Wikidata ID>; validação/teste recebem piso(n/5), ao menos uma se n>=3; restante treino.",
                "genre:<ID>, type:<ID> e director:<ID> (genre-type-director-v3); sem UUID, título, disponibilidade ou nota como feature.",
                "Nota pessoal atual em décimos / 10.0; zero válido, ausência excluída do supervisionado.",
                "Vocabulário somente do treino e dos gêneros declarados; prior 3/(3+n), suporte explícito somente do treino; IDs únicos, cada bloco dividido pela quantidade de IDs conhecidos; categorias desconhecidas ignoradas.",
                "Uniforme por obra; sessões não duplicam exemplos. Datas preservadas para comparação com content-v3.",
                "Escolher hiperparâmetros na validação, testar uma vez; MAE contra média do treino. Comparar content-v3 e ordem geral no mesmo recorte sem usar labels retidos no perfil.",
                List.of("Somente nota atual: updatedAt não prova a disponibilidade histórica da nota; sem avaliação temporal retrospectiva.",
                        "Catálogo e pool atuais congelados, sem reconstruir a cobertura passada.",
                        "Sem bloqueio estrutural ainda exige revisão de quantidade, cobertura e representatividade; não garante qualidade.",
                        "MAE não comprova melhor descoberta. Precision/Recall exigem relevância, K e elegibilidade definidos em outro protocolo.",
                        "Fixtures validam preparação, não preferência real. Nenhum modelo treinado ou ativado neste marco."));
        return new Dataset(FORMAT, now, sha256(JSON.writeValueAsString(inputs)), inputs, permission, protocol, coverage, split, List.copyOf(blockers));
    }

    private static String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
