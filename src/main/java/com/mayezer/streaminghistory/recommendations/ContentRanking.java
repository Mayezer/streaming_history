package com.mayezer.streaminghistory.recommendations;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.AbstractList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.TreeMap;

import com.mayezer.streaminghistory.catalog.CatalogData.Named;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;

final class ContentRanking {
    private ContentRanking() {}
    private record Feature(String block, String id) {}

    private record Match(String block, Named feature, List<Contribution> sources, int divisor) {}

    /** Immutable view of shared profile terms; avoid retaining a copy for every candidate. */
    private static final class Contributions extends AbstractList<Contribution> implements RandomAccess {
        private final List<Match> matches;
        private final int size;
        Contributions(List<Match> matches) {
            this.matches = List.copyOf(matches);
            this.size = matches.stream().mapToInt(match -> match.sources().size()).sum();
        }
        @Override public int size() { return size; }
        @Override public Contribution get(int index) {
            java.util.Objects.checkIndex(index, size);
            for (Match match : matches) {
                if (index < match.sources().size()) {
                    Contribution source = match.sources().get(index);
                    return new Contribution(match.block(), match.feature(), source.movieId(), source.title(),
                            source.scoreTenths(), source.viewings(), source.signal(), source.repetition(),
                            source.recency(), source.value() / match.divisor());
                }
                index -= match.sources().size();
            }
            throw new IndexOutOfBoundsException();
        }
        double score() {
            // Same term order and DoubleStream.sum as the materialized list, including negative terms.
            return matches.stream().flatMapToDouble(match -> match.sources().stream()
                    .mapToDouble(source -> source.value() / match.divisor())).sum();
        }
    }

    static Ranking rank(Pool pool, List<Evidence> evidence) { return rank(pool, evidence, 0.1); }

    // O segundo valor permite comparar consumo sem nota com u=0 nas fixtures, sem configuração de produto.
    static Ranking rank(Pool pool, List<Evidence> evidence, double unratedSignal) {
        LocalDate today = pool.generatedAt().atZone(ZoneOffset.UTC).toLocalDate();
        Map<Feature, List<Contribution>> profile = new LinkedHashMap<>();
        for (Evidence item : evidence.stream().sorted(Comparator.comparing(Evidence::movieId)).toList()) {
            if (RecommendationEligibility.country(item.film().productionCountries()) != RecommendationEligibility.ELIGIBLE) continue;
            double signal = item.scoreTenths() == null ? unratedSignal : (item.scoreTenths() - 50) / 50.0;
            double repetition = 1 + 0.25 * Math.min(Math.log1p(item.dates().size()), 2);
            double recency = item.dates().stream().filter(java.util.Objects::nonNull).mapToDouble(date ->
                    0.5 + 0.5 * Math.exp(-Math.max(0, ChronoUnit.DAYS.between(date, today)) / 365.0))
                    .average().orElse(1);
            add(profile, item, "gênero", item.film().genres(), 0.6, signal, repetition, recency);
            add(profile, item, "direção", item.film().directors(), 0.4, signal, repetition, recency);
        }
        profile.replaceAll((feature, contributions) -> List.copyOf(contributions));
        List<Suggestion> suggestions = new ArrayList<>();
        for (Candidate candidate : pool.items()) {
            List<Match> matches = new ArrayList<>();
            match(profile, matches, "gênero", candidate.snapshot().film().genres());
            match(profile, matches, "direção", candidate.snapshot().film().directors());
            var contributions = new Contributions(matches);
            suggestions.add(new Suggestion(candidate, contributions.score(), contributions));
        }
        suggestions.sort(Comparator.comparingDouble(Suggestion::score).reversed()
                .thenComparing(item -> item.candidate().snapshot().film().id()));
        Mode mode = suggestions.isEmpty() ? Mode.EMPTY
                : suggestions.stream().anyMatch(s -> s.score() > 0) ? Mode.PERSONALIZED
                : suggestions.stream().anyMatch(s -> !s.contributions().isEmpty()) ? Mode.INSUFFICIENT : Mode.GENERAL;
        return new Ranking(pool, List.copyOf(suggestions), mode, "content-v1");
    }

    private static void add(Map<Feature, List<Contribution>> profile, Evidence evidence, String block,
            List<Named> features, double weight, double signal, double repetition, double recency) {
        var known = unique(features);
        if (signal == 0) return;
        double value = weight * signal * repetition * recency / Math.max(1, known.size());
        for (Named feature : known.values()) {
            var contribution = new Contribution(block, feature, evidence.movieId(), evidence.film().title(),
                    evidence.scoreTenths(), evidence.dates().size(), signal, repetition, recency, value);
            profile.computeIfAbsent(new Feature(block, feature.id()), key -> new ArrayList<>()).add(contribution);
        }
    }

    private static void match(Map<Feature, List<Contribution>> profile, List<Match> matches,
            String block, List<Named> features) {
        var known = unique(features);
        for (Named feature : known.values()) {
            var sources = profile.getOrDefault(new Feature(block, feature.id()), List.of());
            if (!sources.isEmpty()) matches.add(new Match(block, feature, sources, known.size()));
        }
    }

    private static Map<String, Named> unique(List<Named> features) {
        Map<String, Named> known = new TreeMap<>();
        if (features != null) for (Named feature : features) known.putIfAbsent(feature.id(), feature);
        return known;
    }
}
