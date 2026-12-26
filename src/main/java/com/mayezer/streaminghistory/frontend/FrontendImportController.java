package com.mayezer.streaminghistory.frontend;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.mayezer.streaminghistory.imports.*;
import com.mayezer.streaminghistory.history.HistoryProblem;

@RestController
@RequestMapping("/api/frontend/imports")
public class FrontendImportController {
    private final FrontendImportService forms;
    private final ImportService imports;
    private final ImportWorker worker;
    private final ReconciliationService reconciliation;
    public FrontendImportController(FrontendImportService forms, ImportService imports, ImportWorker worker,
            ReconciliationService reconciliation) {
        this.forms = forms; this.imports = imports; this.worker = worker; this.reconciliation = reconciliation;
    }
    @GetMapping
    FrontendImports.Index index(@RequestParam(defaultValue = "0") int page, CsrfToken token) {
        return forms.index(page, csrf(token));
    }
    @PostMapping(consumes = "multipart/form-data")
    FrontendImports.Uploaded upload(@RequestParam String source, @RequestParam String format, @RequestParam String scope,
            @RequestParam(defaultValue = "false") boolean confirmNewScope, @RequestParam MultipartFile file) {
        return new FrontendImports.Uploaded(imports.upload(source, format, scope, confirmNewScope, file));
    }
    @GetMapping("/{batch}")
    FrontendImports.Report report(@PathVariable UUID batch, @RequestParam(defaultValue = "0") int page, CsrfToken token) {
        return forms.report(batch, page, csrf(token));
    }
    @PostMapping(value = "/{batch}/process", consumes = "application/x-www-form-urlencoded")
    @ResponseStatus(HttpStatus.ACCEPTED)
    FrontendImports.Accepted process(@PathVariable UUID batch) {
        worker.start(batch); return new FrontendImports.Accepted(true);
    }
    @GetMapping("/{batch}/items/{id}")
    FrontendImports.Review review(@PathVariable UUID batch, @PathVariable UUID id, @RequestParam(required = false) String title,
            @RequestParam(required = false) UUID movieId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "0") int receiptPage, @RequestParam(defaultValue = "0") int eventPage, CsrfToken token) {
        return forms.review(batch, id, title, movieId, page, receiptPage, eventPage, csrf(token));
    }
    @PostMapping(value = "/{batch}/items/{id}", consumes = "application/x-www-form-urlencoded")
    FrontendImports.Accepted decide(@PathVariable UUID batch, @PathVariable UUID id,
            @RequestParam String version, @ModelAttribute ImportData.Decision decision, BindingResult binding) {
        if (binding.hasErrors()) throw new HistoryProblem(422, "Confira a decisão, os identificadores, as versões e a data.");
        reconciliation.decide(batch, id, decision); return new FrontendImports.Accepted(true);
    }
    private static FrontendMovie.Csrf csrf(CsrfToken token) { return new FrontendMovie.Csrf(token.getHeaderName(), token.getToken()); }
}
