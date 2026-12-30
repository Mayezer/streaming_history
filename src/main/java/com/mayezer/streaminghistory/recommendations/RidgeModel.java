package com.mayezer.streaminghistory.recommendations;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.CatalogData.Named;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;

final class RidgeModel {
    private static final PreferencePolicy POLICY = PreferencePolicy.CURRENT;
    static final int MAX_BYTES = 10_000_000;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final JsonNode document;
    private final Map<String, Double> coefficients;
    private final double intercept;

    private RidgeModel(JsonNode document, Map<String, Double> coefficients, double intercept) {
        this.document = document;
        this.coefficients = Map.copyOf(coefficients);
        this.intercept = intercept;
    }

    static RidgeModel read(byte[] raw, String checksum) {
        try {
            require(raw != null && raw.length > 0 && raw.length <= MAX_BYTES);
            require(checksum != null && checksum.matches("[0-9a-f]{64}") && checksum.equals(sha256(raw)));
            JsonNode root = JSON.readTree(raw);
            fields(root, "format", "strategy", "active", "dataKind", "snapshotSha256", "experimentFileSha256",
                    "snapshotGeneratedAt", "split", "permission", "coverage", "features", "parameters", "selection",
                    "metrics", "candidateComparison", "environment", "limitations", "modelVersion");
            boolean automatic = text(root, "format").equals("recommender-model/v6");
            require(text(root, "format").equals(automatic ? "recommender-model/v6" : "recommender-model/v5")
                    && text(root, "strategy").equals(automatic ? "ridge-v6" : "ridge-v5"));
            require(root.path("active").isBoolean() && !root.path("active").asBoolean());
            require(Set.of("personal", "fixture").contains(text(root, "dataKind")));
            require(text(root, "modelVersion").matches((automatic ? "ridge-v6-" : "ridge-v5-") + "[0-9a-f]{16}"));
            for (String key : List.of("snapshotSha256", "experimentFileSha256")) require(text(root, key).matches("[0-9a-f]{64}"));
            java.time.Instant.parse(text(root, "snapshotGeneratedAt"));
            var permission = root.path("permission");
            require(text(permission, "provider").equals("WIKIDATA") && text(permission, "license").equals("CC0-1.0"));
            require(text(permission, "policyUrl").equals("https://www.wikidata.org/wiki/Wikidata:Licensing")
                    && text(permission, "licenseUrl").equals("https://creativecommons.org/publicdomain/zero/1.0/"));
            var features = root.path("features");
            fields(features, "prior", "version", "policy", "vocabulary", "normalization", "fitPartition");
            require(features.path("policy").equals(JSON.valueToTree(POLICY)));
            require(text(features, "version").equals(POLICY.version()) && text(features, "fitPartition").equals(automatic ? "all-rated" : "train"));
            require(text(features, "normalization").equals("unique known IDs per block / known count; unknown IDs ignored"));
            var prior = features.path("prior");
            fields(prior, "profile", "support");
            var profile = JSON.treeToValue(prior.path("profile"), GenreProfile.class);
            require(JSON.valueToTree(profile).equals(prior.path("profile")));
            require(prior.path("support").isObject() && prior.path("support").size() == profile.genres().size());
            for (String id : profile.genres()) {
                var count = prior.path("support").path(id);
                require(count.isIntegralNumber() && count.canConvertToInt() && count.asInt() >= 0
                        && count.asInt() <= root.path("split").path("train").size());
            }
            var vocabulary = strings(features.path("vocabulary"));
            require(profile.genres().stream().allMatch(id -> vocabulary.contains("genre:" + id)));
            require(!vocabulary.isEmpty() && vocabulary.size() <= 100_000);
            require(vocabulary.equals(vocabulary.stream().distinct().sorted().toList()));
            require(vocabulary.stream().allMatch(s -> s.matches("(genre|type|director):Q[1-9][0-9]{0,18}")));
            var parameters = root.path("parameters");
            fields(parameters, "alpha", "solver", "fitIntercept", "sampleWeight", "seed", "seedReason",
                    "coefficients", "intercept", "prediction");
            require(Set.of(0.1, 1.0, 10.0).contains(number(parameters.path("alpha"))));
            if (automatic) require(number(parameters.path("alpha")) == 1.0);
            require(text(parameters, "solver").equals("svd") && parameters.path("fitIntercept").isBoolean()
                    && parameters.path("fitIntercept").asBoolean() && text(parameters, "sampleWeight").equals("uniform"));
            require(parameters.path("seed").isNull());
            require(text(parameters, "prediction").equals("bounded grouped affinity v2"));
            var weights = parameters.path("coefficients");
            require(weights.isArray() && weights.size() == vocabulary.size());
            Map<String, Double> coefficients = new TreeMap<>();
            require(vocabulary.stream().anyMatch(v -> !v.startsWith("director:")));
            for (int i = 0; i < vocabulary.size(); i++) {
                String key = vocabulary.get(i);
                String block = key.substring(0, key.indexOf(':'));
                if (!block.equals("director")) require(key.equals(POLICY.key(key.substring(key.indexOf(':') + 1))));
                double weight = number(weights.get(i));
                require(Math.abs(weight) <= 5 * POLICY.weights().get(block));
                coefficients.put(key, weight);
            }
            double intercept = number(parameters.path("intercept"));
            require(intercept >= -5 && intercept <= 15);
            Set<String> ids = new HashSet<>();
            fields(root.path("split"), "train", "validation", "test");
            for (String partition : List.of("train", "validation", "test")) {
                var members = strings(root.path("split").path(partition));
                require(automatic && !partition.equals("train") ? members.isEmpty() : !members.isEmpty());
                for (String id : members) require(id.matches("Q[1-9][0-9]{0,18}") && ids.add(id));
                if (!partition.equals("train") && !automatic) {
                    var metrics = root.path("metrics").path(partition);
                    fields(metrics, "count", "ridgeMae", "trainingMeanMae");
                    require(metrics.path("count").isIntegralNumber() && metrics.path("count").asLong() == members.size());
                    require(number(metrics.path("ridgeMae")) >= 0 && number(metrics.path("trainingMeanMae")) >= 0);
                }
            }
            if (automatic) {
                fields(root.path("metrics"), "validation", "test");
                require(root.path("metrics").path("validation").isNull() && root.path("metrics").path("test").isNull());
            }
            for (String key : List.of("coverage", "selection", "candidateComparison", "environment")) require(root.path(key).isObject());
            require(!strings(root.path("limitations")).isEmpty());
            finiteNumbers(root);
            return new RidgeModel(root, coefficients, intercept);
        } catch (Exception failure) {
            throw new HistoryProblem(422, "Modelo inválido ou incompatível. Confira o JSON, o checksum e o exportador atual; a estratégia anterior foi preservada.");
        }
    }

    String version() { return document.path("modelVersion").asText(); }
    String snapshotSha256() { return document.path("snapshotSha256").asText(); }
    boolean personal() { return document.path("dataKind").asText().equals("personal"); }
    boolean automatic() { return document.path("format").asText().equals("recommender-model/v6"); }
    double intercept() { return intercept; }
    double mae(String partition) { return document.path("metrics").path(partition).path("ridgeMae").asDouble(); }
    double meanMae(String partition) { return document.path("metrics").path(partition).path("trainingMeanMae").asDouble(); }
    int count(String partition) { return document.path("split").path(partition).size(); }

    boolean matchesPreferences(GenreProfile profile) {
        return document.path("features").path("prior").path("profile").equals(JSON.valueToTree(profile));
    }

    boolean matches(TrainingDataset.Dataset dataset) {
        if (!matchesPreferences(dataset.inputs().preferences()) || !snapshotSha256().equals(dataset.snapshotSha256()) || !automatic() && dataset.blocked()) return false;
        if (!document.path("permission").equals(JSON.valueToTree(dataset.permission()))) return false;
        List<String> train;
        if (automatic()) {
            var metadata = dataset.inputs().catalog().stream().filter(m -> m.hasFeatures())
                    .map(TrainingDataset.Metadata::externalId).collect(java.util.stream.Collectors.toSet());
            train = dataset.inputs().personal().stream().filter(p -> p.scoreTenths() != null && metadata.contains(p.externalId()))
                    .map(TrainingDataset.Personal::externalId).sorted().toList();
            if (train.isEmpty() || !document.path("split").path("train").equals(JSON.valueToTree(train))) return false;
        } else {
            if (!document.path("split").equals(JSON.valueToTree(dataset.split()))) return false;
            train = dataset.split().train();
        }
        Set<String> training = Set.copyOf(train);
        Set<String> expected = new HashSet<>();
        for (String id : dataset.inputs().preferences().genres()) {
            expected.add("genre:" + id);
            long support = dataset.inputs().catalog().stream().filter(m -> training.contains(m.externalId()))
                    .filter(m -> m.genres().contains(id)).count();
            if (document.path("features").path("prior").path("support").path(id).asLong() != support) return false;
        }
        dataset.inputs().catalog().stream().filter(m -> training.contains(m.externalId())).forEach(m -> {
            m.genres().forEach(id -> expected.add(POLICY.key(id)));
            m.directors().forEach(id -> expected.add("director:" + id));
        });
        return coefficients.keySet().equals(expected);
    }

    List<ModelContribution> contributions(Film film) {
        List<ModelContribution> result = new ArrayList<>();
        add(result, "genre", "gênero", POLICY.genres(film.genres(), false));
        add(result, "type", "tipo", POLICY.genres(film.genres(), true));
        double main = result.stream().mapToDouble(ModelContribution::value).sum();
        if (main != 0 && film.directors() != null) {
            var direction = new ArrayList<ModelContribution>();
            add(direction, "director", "direção", film.directors());
            double scale = PreferencePolicy.directorScale(main, direction.stream().mapToDouble(ModelContribution::value).sum());
            if (scale > 0) for (var term : direction) {
                result.add(new ModelContribution(term.block(), term.feature(), term.value() * scale));
            }
        }
        return List.copyOf(result);
    }

    private void add(List<ModelContribution> result, String prefix, String block, List<Named> features) {
        var known = new TreeMap<String, Named>();
        for (Named feature : features) if (coefficients.containsKey(prefix + ":" + feature.id())) known.putIfAbsent(feature.id(), feature);
        for (Named feature : known.values()) {
            result.add(new ModelContribution(block, feature, coefficients.get(prefix + ":" + feature.id()) / known.size()));
        }
    }

    double score(Film film) {
        return intercept + contributions(film).stream().mapToDouble(ModelContribution::value).sum();
    }

    Ranking rank(Pool pool, ModelStatus status) {
        var items = pool.items().stream().map(candidate -> {
            var film = candidate.snapshot().film();
            var terms = contributions(film);
            double score = intercept + terms.stream().mapToDouble(ModelContribution::value).sum();
            return new Suggestion(candidate, score, List.of(), terms);
        }).sorted(Comparator.comparingDouble(Suggestion::score).reversed()
                .thenComparing(s -> s.candidate().snapshot().film().id())).toList();
        boolean supported = items.stream().anyMatch(item -> item.score() != intercept);
        return new Ranking(pool, items, items.isEmpty() ? Mode.EMPTY : supported ? Mode.TRAINED : Mode.INSUFFICIENT, version(), status);
    }

    static String sha256(byte[] raw) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private static String text(JsonNode node, String key) {
        require(node.path(key).isString());
        return node.path(key).asText();
    }
    private static List<String> strings(JsonNode node) {
        require(node.isArray());
        var result = new ArrayList<String>();
        for (JsonNode value : node) { require(value.isString()); result.add(value.asText()); }
        return List.copyOf(result);
    }
    private static double number(JsonNode node) {
        require(node.isNumber() && Double.isFinite(node.asDouble()));
        return node.asDouble();
    }
    private static void finiteNumbers(JsonNode node) {
        if (node.isNumber()) number(node);
        for (JsonNode child : node) finiteNumbers(child);
    }
    private static void fields(JsonNode node, String... expected) {
        require(node.isObject() && node.propertyNames().equals(Set.of(expected)));
    }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Artefato incompatível.");
    }
}
