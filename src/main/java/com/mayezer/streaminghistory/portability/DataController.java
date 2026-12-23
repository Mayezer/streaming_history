package com.mayezer.streaminghistory.portability;

import java.io.IOException;
import java.time.Instant;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

import com.mayezer.streaminghistory.history.HistoryProblem;

@Controller
public class DataController {
    static final String PREVIEW = DataController.class.getName() + ".preview";
    record Preview(byte[] bytes, String hash, Instant expiresAt) { }
    private final DataService service;
    public DataController(DataService service) { this.service = service; }

    @GetMapping("/data")
    String page() { return "data"; }

    @GetMapping("/data/export")
    ResponseEntity<byte[]> export() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("Content-Disposition", "attachment; filename=\"streaming-history-export-v1.json\"")
                .contentType(MediaType.APPLICATION_JSON).body(service.export());
    }

    @PostMapping("/data/restore/validate")
    String validate(@RequestParam MultipartFile file, HttpSession session, Model model) {
        session.removeAttribute(PREVIEW);
        byte[] bytes;
        if (file.getSize() > PortableData.MAX_BYTES) throw new HistoryProblem(422, "A exportação aceita até 50 MB.");
        try (var input = file.getInputStream()) { bytes = input.readNBytes(PortableData.MAX_BYTES + 1); }
        catch (IOException failure) { throw new HistoryProblem(422, "Não foi possível ler a exportação. Selecione o arquivo novamente."); }
        var root = PortableData.read(bytes);
        var preview = new Preview(bytes, PortableData.sha256(bytes), Instant.now().plusSeconds(600));
        session.setAttribute(PREVIEW, preview);
        model.addAttribute("counts", root.path("counts"));
        model.addAttribute("exportedAt", root.path("exported_at").asText());
        model.addAttribute("hash", preview.hash()); model.addAttribute("expiresAt", preview.expiresAt());
        return "data-preview";
    }

    @PostMapping("/data/restore/confirm")
    String confirm(@RequestParam String hash, @RequestParam(defaultValue = "false") boolean confirmed,
            HttpSession session, Model model) {
        var preview = session.getAttribute(PREVIEW);
        if (!(preview instanceof Preview stored) || !stored.expiresAt().isAfter(Instant.now()) || !stored.hash().equals(hash)) {
            session.removeAttribute(PREVIEW);
            throw new HistoryProblem(409, "Prévia ausente, alterada ou expirada. Valide novamente o arquivo nesta sessão.");
        }
        if (!confirmed) throw new HistoryProblem(422, "Confirme a restauração em uma instalação vazia.");
        service.restore(stored.bytes());
        session.removeAttribute(PREVIEW);
        model.addAttribute("restored", true);
        return "data";
    }
}
