package com.mayezer.streaminghistory.catalog;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;

@Service
public class CatalogService {
    private final WikidataClient client;
    private final CatalogRepository repository;
    private final boolean enabled;
    private final Map<String, Results> searches = new LinkedHashMap<>();
    private final Map<String, Instant> searchExpiry = new LinkedHashMap<>();

    public CatalogService(WikidataClient client, CatalogRepository repository,
            @Value("${catalog.enabled:true}") boolean enabled) {
        this.client = client;
        this.repository = repository;
        this.enabled = enabled;
    }

    public synchronized Results search(String title, Integer year, int page) {
        title = title == null ? "" : title.strip();
        if (title.isEmpty() || title.length() > 300 || page < 0 || page > 99
                || (year != null && (year < 1 || year > 9999))) {
            throw new HistoryProblem(400, "Busca: informe título de 1 a 300 caracteres, ano válido e página entre 1 e 100.");
        }
        String key = title + "\n" + year + "\n" + page;
        Results cached = searches.get(key);
        if (cached != null && searchExpiry.get(key).isAfter(Instant.now())) return cached;
        try {
            requireEnabled();
            var found = client.search(title, page);
            Instant now = Instant.now();
            List<Snapshot> snapshots = found.films().stream().map(film -> new Snapshot(film, now,
                    now.plus(Duration.ofHours(24)))).toList();
            snapshots.forEach(repository::save);
            Results results = new Results(snapshots.stream().filter(s -> year == null || year.equals(s.film().year()))
                    .toList(), page, found.hasNext() && page < 99, null);
            if (searches.size() == 100) {
                String oldest = searches.keySet().iterator().next();
                searches.remove(oldest);
                searchExpiry.remove(oldest);
            }
            searches.put(key, results);
            searchExpiry.put(key, now.plus(Duration.ofHours(1)));
            return results;
        } catch (HistoryProblem problem) {
            if (cached == null || problem.status() != 503) throw problem;
            return new Results(cached.items(), page, cached.hasNext(),
                    "Fonte indisponível. Resultados da busca anterior; confira a data do cache.");
        }
    }

    /** Local presentation reads never invoke the provider, even after cache expiry. */
    public synchronized Optional<Results> cachedSearch(String title, Integer year, int page) {
        title = title == null ? "" : title.strip();
        if (title.length() > 300 || page < 0 || page > 99 || (year != null && (year < 1 || year > 9999)))
            throw new HistoryProblem(400, "Busca: informe título de até 300 caracteres, ano válido e página entre 1 e 100.");
        String key = title + "\n" + year + "\n" + page;
        Results result = searches.get(key);
        if (result == null) return Optional.empty();
        return Optional.of(new Results(result.items(), page, result.hasNext(), searchExpiry.get(key).isAfter(Instant.now())
                ? result.warning() : "Resultados anteriores. O cache da busca venceu; consulte a fonte explicitamente para atualizar."));
    }

    public Optional<Snapshot> cachedDetail(String id) { validateId(id); return repository.snapshot(id); }
    public Optional<String> externalId(UUID movieId) { return repository.externalId(movieId); }
    public boolean enabled() { return enabled; }

    public UUID selectReviewed(String id, UUID target, boolean confirmed, Long revision) {
        validateId(id);
        if (!confirmed) throw new HistoryProblem(422, "Confirme que esta é a obra correta antes de associar.");
        if (revision == null) throw new HistoryProblem(422, "Confira os metadados e a revisão antes de confirmar a identidade.");
        return repository.associateReviewed(id, target, revision);
    }

    public Detail detail(String id, boolean refresh) {
        validateId(id);
        Optional<Snapshot> cached = repository.snapshot(id);
        if (!refresh && cached.isPresent() && !cached.get().stale()) return new Detail(cached.get(), null);
        try {
            requireEnabled();
            Film film = client.detail(id);
            Instant now = Instant.now();
            repository.save(new Snapshot(film, now, now.plus(Duration.ofHours(24))));
            return new Detail(repository.snapshot(id).orElseThrow(), null);
        } catch (HistoryProblem problem) {
            if (cached.isEmpty()) throw problem;
            return new Detail(cached.get(), "A atualização falhou. Metadados anteriores preservados; confira a data do cache.");
        }
    }

    public Optional<Snapshot> local(UUID movieId) {
        return repository.externalId(movieId).flatMap(repository::snapshot);
    }
    public Optional<UUID> localId(String id) { validateId(id); return repository.localId(id); }

    public UUID select(String id, UUID target, boolean confirmed) {
        validateId(id);
        if (!confirmed) throw new HistoryProblem(422, "Confirme que esta é a obra correta antes de associar.");
        if (repository.snapshot(id).isEmpty()) throw new HistoryProblem(422, "Consulte os detalhes do filme antes de confirmar a identidade.");
        return repository.associate(id, target);
    }
    private void requireEnabled() {
        if (!enabled) throw new HistoryProblem(503, "O catálogo externo está desativado. O histórico local continua disponível.");
    }
    private static void validateId(String id) {
        if (id == null || !id.matches("Q[1-9][0-9]{0,14}")) throw new HistoryProblem(400, "Identificador Wikidata inválido.");
    }
}
