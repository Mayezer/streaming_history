package com.mayezer.streaminghistory.recommendations;

import java.util.List;
import java.time.Instant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;

@Service
public class ModelService {
    private final ModelRepository repository;
    private final TrainingService training;
    private final GenrePreferenceService preferences;
    private volatile AutomaticStatus progress = new AutomaticStatus(true, "WAITING", "Aguardando atualização automática.", null, Instant.now());
    public ModelService(ModelRepository repository, TrainingService training, GenrePreferenceService preferences) {
        this.repository = repository;
        this.training = training;
        this.preferences = preferences;
    }

    private record Loaded(RidgeModel model, ModelStatus status) {}

    private Loaded load() {
        var stored = repository.active();
        if (stored.isEmpty()) return new Loaded(null, unavailable("ABSENT", "Nenhum modelo ativado. A baseline content-v3 usa os dados locais atuais."));
        var saved = stored.get();
        try {
            var model = RidgeModel.read(saved.artifact(), saved.sha256());
            if (!model.personal()) throw new IllegalArgumentException("Fixture não é modelo pessoal.");
            boolean current = model.matches(training.snapshot());
            boolean consent = repository.automaticEnabled();
            boolean automatic = consent && model.matchesPreferences(preferences.profile());
            var status = new ModelStatus(current ? "ACTIVE" : automatic ? "UPDATING" : "STALE", current
                    ? automatic ? "Modelo treinado ativo. Suas novas notas serão incorporadas automaticamente."
                            : "Modelo treinado ativo. Pesos fixos; as alterações locais exigem novo treino e ativação."
                    : automatic ? "Atualizando com seus dados mais recentes. O último modelo válido continua disponível."
                            : consent ? "As preferências mudaram. A baseline content-v3 usa o perfil atual enquanto o aprendizado automático prepara um modelo compatível."
                            : "Modelo desatualizado: os insumos mudaram. A baseline content-v3 foi recalculada; exporte novo snapshot, treine e ative novamente.",
                    model.version(), saved.activatedAt(), model.intercept(), model.count("train"),
                    model.automatic() ? null : new ModelMetrics(model.count("validation"), model.mae("validation"), model.meanMae("validation")),
                    model.automatic() ? null : new ModelMetrics(model.count("test"), model.mae("test"), model.meanMae("test")));
            return new Loaded(current || automatic ? model : null, status);
        } catch (HistoryProblem | IllegalArgumentException invalid) {
            return new Loaded(null, unavailable("INVALID", "Modelo armazenado inválido ou incompatível. A baseline content-v3 usa os dados atuais; reative um artefato válido."));
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ModelStatus status() { return load().status(); }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Ranking rank(Pool pool, List<Evidence> evidence) {
        var loaded = load();
        var status = loaded.status();
        if (loaded.model() != null) {
            try { return loaded.model().rank(pool, status); }
            catch (IllegalArgumentException invalid) {
                status = unavailable("INVALID", "O modelo produziu pontuação inválida. A baseline content-v3 usa os dados atuais.");
            }
        }
        var baseline = ContentRanking.rank(pool, evidence, preferences.profile());
        return new Ranking(pool, baseline.items(), baseline.mode(), baseline.strategy(), status);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void activate(byte[] artifact, String checksum, boolean reviewed) {
        if (!reviewed) throw new HistoryProblem(422, "Confirme a revisão dos dados, das métricas e das limitações antes de ativar.");
        var model = RidgeModel.read(artifact, checksum);
        if (!model.personal()) throw new HistoryProblem(422, "Artefatos fictícios validam o pipeline e não podem ser ativados como preferência pessoal.");
        if (!model.matches(training.snapshot())) {
            throw new HistoryProblem(409, "O modelo não corresponde aos dados atuais ou os dados estão bloqueados. Exporte novo snapshot e treine novamente; o modelo anterior foi preservado.");
        }
        repository.automaticEnabled(false);
        repository.activate(artifact, checksum);
    }

    @Transactional
    public void deactivate() { repository.automaticEnabled(false); repository.deactivate(); }

    @Transactional
    public void enableAutomatic() {
        repository.automaticEnabled(true);
        automaticProgress("WAITING", "Aprendizado automático ativado. Aguardando a atualização em segundo plano.", null);
    }

    @Transactional(readOnly = true)
    public AutomaticStatus automaticStatus() {
        return repository.automaticEnabled() ? progress
                : new AutomaticStatus(false, "DISABLED", "Aprendizado automático desativado.", null, null);
    }

    void automaticProgress(String state, String message, String version) {
        progress = new AutomaticStatus(true, state, message, version, Instant.now());
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void activateAutomatically(byte[] artifact, String checksum) {
        if (!repository.lockAutomaticEnabled()) throw new HistoryProblem(409, "Aprendizado automático desativado.");
        var model = RidgeModel.read(artifact, checksum);
        if (!model.personal() || !model.automatic() || !model.matches(training.snapshot())) {
            throw new HistoryProblem(409, "Os dados mudaram durante a atualização. Uma nova tentativa usará as notas mais recentes.");
        }
        repository.activate(artifact, checksum);
    }

    private static ModelStatus unavailable(String state, String message) {
        return new ModelStatus(state, message, null, null, null, 0, null, null);
    }
}
