package com.mayezer.streaminghistory.imports;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.view.RedirectView;

@Controller
public class ImportController {
    private final ImportService service;
    public ImportController(ImportService service) { this.service = service; }

    @GetMapping("/imports")
    String index(@RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("batches", service.batches(page));
        model.addAttribute("scopes", service.scopes());
        model.addAttribute("format", NetflixCsvParser.FORMAT);
        return "imports";
    }

    @PostMapping("/imports")
    RedirectView upload(@RequestParam String source, @RequestParam String format, @RequestParam String scope,
            @RequestParam(defaultValue = "false") boolean confirmNewScope, @RequestParam MultipartFile file) {
        UUID id = service.upload(source, format, scope, confirmNewScope, file);
        var redirect = new RedirectView("/imports/" + id, true);
        redirect.setStatusCode(HttpStatus.SEE_OTHER);
        return redirect;
    }

    @GetMapping("/imports/{id}")
    String report(@PathVariable UUID id, @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("report", service.report(id, page));
        return "import-report";
    }
}
