package com.mayezer.streaminghistory.recommendations;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.WikidataClient;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;

@Service
public class CandidateService {
    private final CandidateRepository repository;
    private final WikidataClient client;
    private final boolean enabled;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean();

    @Autowired
    public CandidateService(CandidateRepository repository, WikidataClient client,
            @Value("${catalog.enabled:true}") boolean enabled) {
        this(repository, client, enabled, Clock.systemUTC());
    }

    CandidateService(CandidateRepository repository, WikidataClient client, boolean enabled, Clock clock) {
        this.repository = repository;
        this.client = client;
        this.enabled = enabled;
        this.clock = clock;
    }

    public Pool pool() { return repository.pool(); }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Ranking recommendations() {
        return ContentRanking.rank(repository.pool(), repository.evidence());
    }
    public boolean running() { return running.get(); }
    public boolean enabled() { return enabled; }

    public void refresh() {
        if (!enabled) throw new HistoryProblem(503, "O catálogo externo está desativado. Os candidatos locais continuam disponíveis.");
        if (!running.compareAndSet(false, true)) throw new HistoryProblem(409, "Já existe uma atualização em andamento. Aguarde e recarregue a lista.");
        try {
            Instant now = clock.instant();
            var previous = repository.refresh();
            if (previous.isPresent() && previous.get().attemptedAt().plusSeconds(60).isAfter(now)) {
                throw new HistoryProblem(429, "Aguarde um minuto entre tentativas de atualização dos candidatos.");
            }
            var films = new LinkedHashMap<String, Film>();
            try {
                for (int page = 0; page < 5; page++) {
                    var found = client.discover(page);
                    for (Film film : found.films()) films.put(film.id(), film);
                    if (!found.hasNext()) break;
                }
            } catch (HistoryProblem problem) {
                repository.failed(now);
                return;
            }
            repository.replace(List.copyOf(films.values()), now);
        } finally { running.set(false); }
    }
}
