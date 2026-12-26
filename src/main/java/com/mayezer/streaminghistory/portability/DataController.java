package com.mayezer.streaminghistory.portability;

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


@Controller
public class DataController {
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
        synchronized (session) {
            var summary = DataPreviews.validate(file, session);
            var preview = DataPreviews.active(session);
            model.addAttribute("counts", PortableData.read(preview.bytes()).path("counts"));
            model.addAttribute("exportedAt", summary.exportedAt());
            model.addAttribute("hash", preview.hash()); model.addAttribute("expiresAt", summary.expiresAt());
        }
        return "data-preview";
    }

    @PostMapping("/data/restore/confirm")
    String confirm(@RequestParam String hash, @RequestParam(defaultValue = "false") boolean confirmed,
            HttpSession session, Model model) {
        DataPreviews.restore(session, hash, confirmed, true, service);
        model.addAttribute("restored", true);
        return "data";
    }
}
