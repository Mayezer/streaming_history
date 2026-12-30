package com.mayezer.streaminghistory.recommendations;

import java.util.List;
import java.util.TreeMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.CatalogData.Named;
import com.mayezer.streaminghistory.history.HistoryProblem;
import tools.jackson.databind.json.JsonMapper;

@Service
public class GenrePreferenceService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    public record State(GenreProfile profile, long revision, List<Named> options) {}
    public GenrePreferenceService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional(readOnly = true)
    public GenreProfile profile() {
        return JSON.readValue(jdbc.queryForObject("SELECT profile::text FROM recommendation_preference WHERE singleton", String.class), GenreProfile.class);
    }

    @Transactional(readOnly = true)
    public State state() {
        return jdbc.queryForObject("SELECT profile::text, revision FROM recommendation_preference WHERE singleton",
                (rs, n) -> {
                    var profile = JSON.readValue(rs.getString(1), GenreProfile.class);
                    return new State(profile, rs.getLong(2), options(profile));
                });
    }

    private List<Named> options(GenreProfile profile) {
        var result = new TreeMap<String, Named>();
        String[] labels = {"Comédia", "Velho Oeste", "Ação", "Terror", "Guerra", "Ficção científica"};
        for (int i = 0; i < labels.length; i++) {
            String id = GenreProfile.INITIAL.genres().get(i);
            result.put(id, new Named(id, labels[i]));
        }
        jdbc.query("SELECT document::text FROM catalog_metadata WHERE provider = 'WIKIDATA'", (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            var film = JSON.readValue(rs.getString(1), Film.class);
            PreferencePolicy.CURRENT.genres(film.genres(), false).forEach(genre -> result.putIfAbsent(genre.id(), genre));
        });
        profile.genres().forEach(id -> result.putIfAbsent(id, new Named(id, id)));
        return List.copyOf(result.values());
    }

    @Transactional
    public void save(List<String> genres, Long revision) {
        if (revision == null || revision < 0) throw new HistoryProblem(422, "Releia as preferências antes de salvar.");
        GenreProfile profile;
        try { profile = new GenreProfile(GenreProfile.VERSION, genres); }
        catch (IllegalArgumentException invalid) { throw new HistoryProblem(422, "Selecione até 64 gêneros válidos, sem repetições."); }
        var state = state();
        var known = new java.util.HashSet<>(state.profile().genres());
        state.options().forEach(option -> known.add(option.id()));
        if (!known.containsAll(profile.genres())) throw new HistoryProblem(422, "Um gênero não está disponível no catálogo local. Releia as preferências.");
        if (jdbc.update("UPDATE recommendation_preference SET profile = ?::jsonb, revision = revision + 1 WHERE singleton AND revision = ?",
                JSON.writeValueAsString(profile), revision) != 1) {
            throw new HistoryProblem(409, "As preferências mudaram em outra aba. Releia os dados antes de salvar.");
        }
    }
}
