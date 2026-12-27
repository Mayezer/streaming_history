package com.mayezer.streaminghistory.frontend;

import java.util.List;
import java.util.UUID;

public record FrontendMovies(List<Movie> items, int number, long total, boolean hasNext) {
    public record Movie(UUID id, String title, Integer year) {}
    public record Filter(String title, Integer year, Integer page) {
        public int pageNumber() { return page == null ? 0 : page; }
    }
}
