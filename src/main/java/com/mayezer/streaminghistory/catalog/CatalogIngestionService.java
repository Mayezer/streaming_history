package com.mayezer.streaminghistory.catalog;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.recommendations.GenrePreferenceService;

/** Explicit bounded ingestion; every committed page has a durable continuation. */
@Service
public class CatalogIngestionService {
    private final CatalogIngestionRepository repository;
    private final WikidataClient client;
    private final GenrePreferenceService preferences;
    private final boolean enabled;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean();

    @Autowired
    public CatalogIngestionService(CatalogIngestionRepository repository, WikidataClient client,
            GenrePreferenceService preferences, @Value("${catalog.enabled:true}") boolean enabled) {
        this(repository, client, preferences, enabled, Clock.systemUTC());
    }
    CatalogIngestionService(CatalogIngestionRepository repository, WikidataClient client,
            GenrePreferenceService preferences, boolean enabled, Clock clock) {
        this.repository = repository; this.client = client; this.preferences = preferences;
        this.enabled = enabled; this.clock = clock;
    }
    public boolean running() { return running.get(); }
    public void refresh(String scope, boolean restart) {
        if (scope == null || !(scope.equals("ALL") || scope.matches("Q[1-9][0-9]{0,14}")))
            throw new HistoryProblem(400, "Escopo de catálogo inválido.");
        if (!scope.equals("ALL") && preferences.state().options().stream().noneMatch(g -> g.id().equals(scope)))
            throw new HistoryProblem(422, "Escolha um gênero disponível no catálogo local.");
        if (!enabled) throw new HistoryProblem(503, "O catálogo externo está desativado. Os candidatos locais continuam disponíveis.");
        if (!running.compareAndSet(false, true)) throw new HistoryProblem(409, "Já existe uma atualização em andamento. Aguarde e releia os dados locais.");
        try {
            var run = repository.begin(scope, restart, clock.instant());
            if (run == null) return;
            try {
                for (int page = 0; page < 5; page++) {
                    var found = client.discoverBatch(scope, run.nextOffset());
                    repository.commitPage(run, found, clock.instant());
                    run = repository.find(run.id());
                    if (!run.state().equals("PARTIAL")) break;
                }
            } catch (HistoryProblem unavailable) {
                Instant retry = client.retryAt();
                repository.fail(run.id(), retry.isAfter(clock.instant()) ? retry : clock.instant().plusSeconds(60), clock.instant());
            } finally { repository.release(run.id()); }
        } finally { running.set(false); }
    }
}
