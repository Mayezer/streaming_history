package com.mayezer.streaminghistory.recommendations;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.WikidataClient;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryData.Page;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;

@Service
public class CandidateService {
    private final CandidateRepository repository;
    private final WikidataClient client;
    private final boolean enabled;
    private final Clock clock;
    private final ModelService models;
    private final AtomicBoolean running = new AtomicBoolean();

    @Autowired
    public CandidateService(CandidateRepository repository, WikidataClient client,
            @Value("${catalog.enabled:true}") boolean enabled, ModelService models) {
        this(repository, client, enabled, models, Clock.systemUTC());
    }

    CandidateService(CandidateRepository repository, WikidataClient client, boolean enabled, ModelService models, Clock clock) {
        this.repository = repository;
        this.client = client;
        this.enabled = enabled;
        this.clock = clock;
        this.models = models;
    }

    public Pool pool() { return repository.pool(); }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Ranking recommendations() {
        return models.rank(repository.pool(), repository.evidence());
    }
    public boolean running() { return running.get(); }
    public boolean enabled() { return enabled; }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Feedback> feedback(int page) {
        if (page < 0 || page > 1_000_000) throw new HistoryProblem(400, "Página inválida.");
        return repository.feedback(page);
    }

    @Transactional
    public void dismiss(String externalId, Long version) {
        requireVersion(version);
        if (externalId == null || !externalId.matches("Q[1-9][0-9]{0,14}")) {
            throw new HistoryProblem(400, "Identificador Wikidata inválido.");
        }
        UUID movieId = repository.feedbackMovie(externalId);
        Feedback current = repository.lockFeedback(movieId);
        if (current.version() != version || current.updatedAt() != null) conflict();
        repository.saveFeedback(movieId, current.version() + 1);
    }

    @Transactional
    public void undoFeedback(UUID movieId, Long version) {
        requireVersion(version);
        Feedback current = repository.lockFeedback(movieId);
        if (current.version() != version || current.updatedAt() == null) conflict();
        repository.deleteFeedback(movieId);
    }

    private static void requireVersion(Long version) {
        if (version == null || version < 0) throw new HistoryProblem(422, "Versão: recarregue a página antes de alterar o desinteresse.");
    }

    private static void conflict() {
        throw new HistoryProblem(409, "O filme ou o desinteresse foi alterado. Recarregue a página antes de tentar novamente.");
    }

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
