package com.mayezer.streaminghistory.recommendations;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static com.mayezer.streaminghistory.recommendations.CandidateData.*;

final class DirectorDiversity {
    private DirectorDiversity() {}

    static Ranking apply(Ranking raw) {
        var counts = new HashMap<String, Integer>();
        var top = new ArrayList<Suggestion>();
        var deferred = new ArrayList<Suggestion>();
        int position = 0;
        for (var item : raw.items()) {
            var suggestion = new Suggestion(item.candidate(), item.score(), item.contributions(),
                    item.modelContributions(), ++position);
            if (top.size() == 10) {
                deferred.add(suggestion);
                continue;
            }
            var directors = item.candidate().snapshot().film().directors();
            var ids = directors == null ? List.<String>of() : directors.stream().map(d -> d.id()).distinct().toList();
            if (ids.stream().anyMatch(id -> counts.getOrDefault(id, 0) >= 2)) {
                deferred.add(suggestion);
                continue;
            }
            top.add(suggestion);
            ids.forEach(id -> counts.merge(id, 1, Integer::sum));
        }
        if (top.size() == 10) top.addAll(deferred);
        return new Ranking(raw.pool(), List.copyOf(top), raw.mode(), raw.strategy(), raw.modelStatus());
    }
}
