package com.mayezer.streaminghistory.recommendations;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static com.mayezer.streaminghistory.recommendations.CandidateData.*;

public record RecommendationComparison(Pool pool, String activeStrategy, ModelStatus modelStatus,
        List<Strategy> strategies) {
    public record Strategy(String label, String version, Mode mode, List<Suggestion> items,
            long sharedWithContent, int genres, int directors, int withoutGenres, int withoutDirectors, Diversity diversity) {}

    static RecommendationComparison compare(Ranking current, Ranking content, GenreProfile preferences) {
        current = DirectorDiversity.apply(current);
        content = DirectorDiversity.apply(content);
        var strategies = new ArrayList<Strategy>();
        if (!current.strategy().equals(content.strategy())) {
            strategies.add(summarize("Modelo em uso", current.strategy(), current, content));
        }
        strategies.add(summarize("Afinidade por conteúdo", content.strategy(), content, content));
        if (!preferences.genres().isEmpty()) {
            var declared = DirectorDiversity.apply(ContentRanking.rank(current.pool(), List.of(), preferences));
            strategies.add(summarize("Gêneros declarados, sem notas", "declared-genres-v1", declared, content));
        }
        var general = DirectorDiversity.apply(ContentRanking.rank(current.pool(), List.of()));
        strategies.add(summarize("Seleção geral por identificador", "general-id-v1", general, content));
        return new RecommendationComparison(current.pool(), current.strategy(), current.modelStatus(), List.copyOf(strategies));
    }

    private static Strategy summarize(String label, String version, Ranking ranking, Ranking content) {
        var top = ranking.items().stream().limit(10).toList();
        var reference = content.items().stream().limit(10).map(s -> s.candidate().snapshot().film().id()).toList();
        var genres = new HashSet<String>();
        var directors = new HashSet<String>();
        int withoutGenres = 0, withoutDirectors = 0;
        for (var item : top) {
            var film = item.candidate().snapshot().film();
            var knownGenres = PreferencePolicy.CURRENT.genres(film.genres(), false);
            if (knownGenres.isEmpty()) withoutGenres++;
            else knownGenres.forEach(g -> genres.add(g.id()));
            if (film.directors() == null || film.directors().isEmpty()) withoutDirectors++;
            else film.directors().forEach(d -> directors.add(d.id()));
        }
        long shared = top.stream().filter(s -> reference.contains(s.candidate().snapshot().film().id())).count();
        return new Strategy(label, version, ranking.mode(), top, shared, genres.size(), directors.size(), withoutGenres, withoutDirectors, ranking.diversity());
    }
}
