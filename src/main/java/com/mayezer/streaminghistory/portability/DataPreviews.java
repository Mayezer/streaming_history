package com.mayezer.streaminghistory.portability;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import com.mayezer.streaminghistory.history.HistoryProblem;

/** One current restoration preview per session across application tabs. */
public final class DataPreviews {
    // Preserve the existing session key while retiring the server-rendered controller.
    static final String KEY = "com.mayezer.streaminghistory.portability.DataController.preview";
    public record Collection(String name, int count) {}
    public record Summary(UUID token, String exportedAt, Instant expiresAt, PortableData.Scope scope,
            com.mayezer.streaminghistory.recommendations.GenreProfile preferences, List<Collection> collections) {}
    record Preview(byte[] bytes, String hash, Instant expiresAt, UUID token) {}
    private DataPreviews() {}

    public static void invalidate(HttpSession session) {
        synchronized (session) { session.removeAttribute(KEY); }
    }

    public static Summary validate(MultipartFile file, HttpSession session) {
        synchronized (session) {
            session.removeAttribute(KEY);
            if (file.getSize() > PortableData.MAX_BYTES) throw new HistoryProblem(422, "A exportação aceita até 50 MB.");
            byte[] bytes;
            try (var input = file.getInputStream()) { bytes = input.readNBytes(PortableData.MAX_BYTES + 1); }
            catch (IOException failure) { throw new HistoryProblem(422, "Não foi possível ler a exportação. Selecione o arquivo novamente."); }
            var root = PortableData.read(bytes);
            var preview = new Preview(bytes, PortableData.sha256(bytes), Instant.now().plusSeconds(600), UUID.randomUUID());
            session.setAttribute(KEY, preview);
            return summary(preview, root);
        }
    }
    public static Summary current(HttpSession session) {
        synchronized (session) {
            var preview = active(session);
            return preview == null ? null : summary(preview, PortableData.read(preview.bytes()));
        }
    }
    static Preview active(HttpSession session) {
        if (session.getAttribute(KEY) instanceof Preview p && p.expiresAt().isAfter(Instant.now())) return p;
        session.removeAttribute(KEY); return null;
    }
    public static void restore(HttpSession session, String token, boolean confirmed, boolean byHash, DataService service) {
        synchronized (session) {
            var p = active(session);
            if (p == null || !(byHash ? p.hash() : p.token().toString()).equals(token)) {
                session.removeAttribute(KEY);
                throw new HistoryProblem(409, "Prévia ausente, alterada ou expirada. Valide novamente o arquivo nesta sessão.");
            }
            if (!confirmed) throw new HistoryProblem(422, "Confirme a restauração em uma instalação vazia.");
            service.restore(p.bytes()); // Locks and destination checks remain in the existing transaction.
            session.removeAttribute(KEY);
        }
    }
    private static Summary summary(Preview p, JsonNode root) {
        return new Summary(p.token(), root.path("exported_at").asText(), p.expiresAt(),
                root.has("scope") ? PortableData.JSON.treeToValue(root.path("scope"), PortableData.Scope.class) : null,
                root.has("preferences") ? PortableData.JSON.treeToValue(root.path("preferences"),
                        com.mayezer.streaminghistory.recommendations.GenreProfile.class) : null,
                root.path("counts").properties().stream().map(e -> new Collection(e.getKey(), e.getValue().asInt())).toList());
    }
}
