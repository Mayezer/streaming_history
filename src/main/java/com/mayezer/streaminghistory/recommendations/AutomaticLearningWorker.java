package com.mayezer.streaminghistory.recommendations;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import javax.sql.DataSource;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import com.mayezer.streaminghistory.history.HistoryProblem;

@Component
public class AutomaticLearningWorker {
    private static final long LOCK = 72819343;
    private final DataSource database;
    private final TrainingService training;
    private final ModelService models;
    private final ModelRepository repository;
    private final AutomaticTrainer trainer;
    private Instant retryAfter = Instant.EPOCH;

    public AutomaticLearningWorker(DataSource database, TrainingService training, ModelService models,
            ModelRepository repository, AutomaticTrainer trainer) {
        this.database = database; this.training = training; this.models = models;
        this.repository = repository; this.trainer = trainer;
    }

    @Scheduled(fixedDelayString = "${recommender.auto-learning.poll-ms:5000}", initialDelayString = "${recommender.auto-learning.initial-ms:1000}")
    public synchronized void update() {
        if (!models.automaticStatus().enabled() || Instant.now().isBefore(retryAfter)) return;
        String version = models.automaticStatus().version();
        try (Connection connection = database.getConnection()) {
            if (!lock(connection, "pg_try_advisory_lock")) return;
            try {
                if (!repository.automaticEnabled()) return;
                var data = training.snapshot();
                var stored = repository.active();
                if (stored.isPresent()) {
                    try {
                        var previous = RidgeModel.read(stored.get().artifact(), stored.get().sha256());
                        version = previous.version();
                        if (previous.personal() && previous.automatic() && previous.matches(data)) {
                            if (!"READY".equals(models.automaticStatus().state()) || !version.equals(models.automaticStatus().version())) {
                                models.automaticProgress("READY", "Modelo atualizado automaticamente com todas as notas utilizáveis.", version);
                            }
                            return;
                        }
                    } catch (HistoryProblem invalid) { /* Um artefato inválido pode ser substituído por um novo treino validado. */ }
                }
                models.automaticProgress("RUNNING", "Aprendendo com suas notas em segundo plano. O último modelo válido continua disponível.", version);
                var artifact = trainer.train(data);
                models.activateAutomatically(artifact.bytes(), artifact.checksum());
                version = RidgeModel.read(artifact.bytes(), artifact.checksum()).version();
                models.automaticProgress("READY", "Modelo atualizado automaticamente com todas as notas utilizáveis.", version);
            } finally { lock(connection, "pg_advisory_unlock"); }
        } catch (HistoryProblem changed) {
            if (changed.status() == 409) {
                models.automaticProgress("WAITING", "As notas mudaram durante o treino. A próxima atualização usará os dados mais recentes.", version);
            } else failed(version);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception failure) { failed(version); }
    }

    private void failed(String version) {
        retryAfter = Instant.now().plusSeconds(30);
        models.automaticProgress("FAILED", "A atualização não foi concluída. O último modelo válido foi preservado; nova tentativa automática em 30 segundos.", version);
    }

    private static boolean lock(Connection connection, String function) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT " + function + "(?)")) {
            statement.setLong(1, LOCK);
            try (var rows = statement.executeQuery()) { rows.next(); return rows.getBoolean(1); }
        }
    }
}
