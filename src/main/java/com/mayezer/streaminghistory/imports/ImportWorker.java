package com.mayezer.streaminghistory.imports;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;

import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.mayezer.streaminghistory.history.HistoryProblem;

@Component
public class ImportWorker {
    private static final long LOCK = 72819342;
    private final DataSource database;
    private final ReconciliationService service;
    private final ImportService imports;
    private final java.util.concurrent.ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicReference<UUID> active = new AtomicReference<>();

    public ImportWorker(DataSource database, ReconciliationService service, ImportService imports) {
        this.database = database; this.service = service; this.imports = imports;
    }

    public void start(UUID batch) {
        imports.report(batch, 0);
        if (!active.compareAndSet(null, batch)) {
            if (!batch.equals(active.get())) throw new HistoryProblem(409, "Outro lote está em processamento. Aguarde sua conclusão.");
            return;
        }
        try { executor.submit(() -> { try { process(batch); } finally { active.set(null); } }); }
        catch (RuntimeException ex) { active.set(null); throw ex; }
    }

    // Lock de sessão permanece entre commits de itens e é liberado pelo PostgreSQL após crash.
    public void process(UUID batch) {
        try (Connection connection = database.getConnection()) {
            if (!tryLock(connection)) return;
            try {
                recover(connection);
                service.begin(batch);
                while (!Thread.currentThread().isInterrupted() && service.processNext(batch)) { }
                if (Thread.currentThread().isInterrupted()) recover(connection);
            } catch (RuntimeException ex) {
                service.failed(batch);
            } finally { unlock(connection); }
        } catch (SQLException ex) {
            throw new HistoryProblem(503, "Não foi possível iniciar o processamento. Confira o banco e tente retomar.");
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        try (Connection connection = database.getConnection()) {
            if (!tryLock(connection)) return;
            try { recover(connection); } finally { unlock(connection); }
        } catch (SQLException ex) { throw new IllegalStateException("Não foi possível recuperar os lotes interrompidos.", ex); }
    }

    private static void recover(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE import_batch SET state = 'INTERRUPTED' WHERE state = 'PROCESSING'");
        }
    }
    private static boolean tryLock(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
            statement.setLong(1, LOCK);
            try (var result = statement.executeQuery()) { result.next(); return result.getBoolean(1); }
        }
    }
    private static void unlock(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            statement.setLong(1, LOCK); statement.execute();
        }
    }
    @PreDestroy void close() { executor.shutdownNow(); }
}
