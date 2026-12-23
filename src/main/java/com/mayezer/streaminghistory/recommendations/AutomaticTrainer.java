package com.mayezer.streaminghistory.recommendations;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class AutomaticTrainer {
    public record Artifact(byte[] bytes, String checksum) {}
    private final Path python;
    public AutomaticTrainer(@Value("${recommender.auto-learning.python:.venv-training/bin/python}") String python) {
        this.python = Path.of(python).toAbsolutePath();
    }

    public Artifact train(TrainingDataset.Dataset data) throws IOException, InterruptedException {
        Path folder = Files.createTempDirectory("streaming-history-learning-",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        Process process = null;
        try {
            byte[] snapshot = JsonMapper.builder().build().writeValueAsBytes(data);
            if (snapshot.length > 20_000_000) throw new IOException("Snapshot excessivo.");
            Path input = Files.createFile(folder.resolve("snapshot.json"),
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            Files.write(input, snapshot);
            var command = new ProcessBuilder(python.toString(), Path.of("training/automatic.py").toAbsolutePath().toString(),
                    "--input", input.toString(), "--output", folder.resolve("model").toString(), "--data-kind", "personal")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
            command.environment().put("OPENBLAS_NUM_THREADS", "1");
            command.environment().put("OMP_NUM_THREADS", "1");
            process = command.start();
            if (!process.waitFor(60, TimeUnit.SECONDS)) throw new IOException("Tempo limite do treino.");
            if (process.exitValue() != 0) throw new IOException("Treino não concluído.");
            byte[] raw;
            try (var stream = Files.newInputStream(folder.resolve("model/model.json"))) { raw = stream.readNBytes(RidgeModel.MAX_BYTES + 1); }
            String checksum = RidgeModel.sha256(raw);
            if (raw.length > RidgeModel.MAX_BYTES || !Files.readString(folder.resolve("model/model.json.sha256")).strip()
                    .equals(checksum + "  model.json")) throw new IOException("Artefato inválido.");
            return new Artifact(raw, checksum);
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                try { process.waitFor(5, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            try (var files = Files.walk(folder)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
}
