package com.mayezer.streaminghistory.recommendations;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.mayezer.streaminghistory.catalog.CatalogData.Named;
import tools.jackson.databind.json.JsonMapper;

public record PreferencePolicy(String version, String taxonomy, List<String> types, Map<String, String> aliases,
        Map<String, Double> weights, String transform, String directorLimit, String eligibility, String prior,
        String diversity) {
    public static final PreferencePolicy CURRENT = JsonMapper.builder().build().readValue(
            PreferencePolicy.class.getResourceAsStream("/recommendations/policy.json"), PreferencePolicy.class);

    String canonical(String id) { return aliases.getOrDefault(id, id); }

    String key(String id) {
        String canonical = canonical(id);
        return (types.contains(canonical) ? "type:" : "genre:") + canonical;
    }

    public List<Named> genres(List<Named> source, boolean typesOnly) {
        var result = new TreeMap<String, Named>();
        if (source != null) for (Named feature : source) {
            String id = canonical(feature.id());
            if (types.contains(id) == typesOnly) result.putIfAbsent(id, new Named(id, feature.label()));
        }
        return List.copyOf(result.values());
    }

    // Cap the final signed residual even when genre and type cancel each other.
    static double directorScale(double main, double direction) {
        if (main == 0 || direction == 0) return 0;
        return Math.min(1, Math.abs(main) / 19 / Math.abs(direction));
    }
}
