package com.mayezer.streaminghistory.recommendations;

import java.util.List;

/** Declared affinity, kept separate from film ratings and viewing activity. */
public record GenreProfile(String version, List<String> genres) {
    public static final String VERSION = "declared-genres-v1";
    public static final GenreProfile INITIAL = new GenreProfile(VERSION,
            List.of("Q157443", "Q172980", "Q188473", "Q200092", "Q369747", "Q471839"));
    public static final GenreProfile EMPTY = new GenreProfile(VERSION, List.of());
    public GenreProfile {
        if (!VERSION.equals(version) || genres == null || genres.size() > 64
                || genres.stream().anyMatch(id -> id == null || !id.matches("Q[1-9][0-9]{0,14}")
                        || !PreferencePolicy.CURRENT.key(id).equals("genre:" + id))
                || genres.stream().distinct().count() != genres.size()) {
            throw new IllegalArgumentException("Invalid declared genre profile");
        }
        genres = genres.stream().sorted().toList();
    }
    public static double priorWeight(long support) { return 3.0 / (3 + support); }
}
