package com.mayezer.streaminghistory.media;

import java.util.UUID;
import org.springframework.stereotype.Service;
import com.mayezer.streaminghistory.catalog.CatalogService;
import com.mayezer.streaminghistory.history.HistoryProblem;

@Service
public class TrailerService {
    public record View(String state, TrailerRepository.Link trailer) {}
    private final CatalogService catalog;
    private final TrailerRepository repository;
    public TrailerService(CatalogService catalog, TrailerRepository repository) {
        this.catalog = catalog; this.repository = repository;
    }

    static UUID movieId(String value) {
        UUID id = UUID.fromString(value);
        if (!id.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException("Identidade de filme inválida.");
        return id;
    }

    public View local(String reference) {
        UUID movie;
        if (reference != null && reference.matches("Q[1-9][0-9]{0,14}")) {
            if (catalog.cachedDetail(reference).isEmpty()) throw new HistoryProblem(404, "Identidade de filme não encontrada.");
            movie = catalog.localId(reference).orElse(null);
            if (movie == null) return new View("UNLINKED", null);
        } else {
            try { movie = movieId(reference); }
            catch (IllegalArgumentException | NullPointerException invalid) { throw new HistoryProblem(400, "Identidade de filme inválida."); }
        }
        if (!repository.rated(movie).orElseThrow(() -> new HistoryProblem(404, "Filme local não encontrado.")))
            return new View("UNRATED", null);
        return repository.find(movie).map(link -> new View("READY", link)).orElseGet(() -> new View("MISSING", null));
    }
}
