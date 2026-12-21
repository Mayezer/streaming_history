package com.mayezer.streaminghistory.imports;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.view.RedirectView;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryService;
import static com.mayezer.streaminghistory.imports.ImportData.*;

@Controller
public class ReconciliationController {
    private final ReconciliationService service;
    private final ImportWorker worker;
    private final HistoryService history;
    public ReconciliationController(ReconciliationService service, ImportWorker worker, HistoryService history) {
        this.service = service; this.worker = worker; this.history = history;
    }

    @PostMapping("/imports/{batch}/process")
    RedirectView process(@PathVariable UUID batch) {
        worker.start(batch); return redirect("/imports/" + batch);
    }

    @GetMapping("/imports/{batch}/items/{id}")
    String review(@PathVariable UUID batch, @PathVariable UUID id, @RequestParam(required = false) String title,
            @RequestParam(required = false) UUID movieId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "0") int receiptPage, @RequestParam(defaultValue = "0") int eventPage, Model model) {
        var review = service.review(batch, id, movieId, receiptPage, eventPage);
        String query = title == null ? review.item().searchTitle().substring(0, Math.min(300, review.item().searchTitle().length())) : title;
        model.addAttribute("review", review); model.addAttribute("title", query); model.addAttribute("movieId", movieId);
        model.addAttribute("movies", history.search(query, null, page));
        if (movieId != null) model.addAttribute("selectedMovie", history.movie(movieId));
        return "import-review";
    }

    @PostMapping("/imports/{batch}/items/{id}")
    RedirectView decide(@PathVariable UUID batch, @PathVariable UUID id, @ModelAttribute Decision decision, BindingResult binding) {
        if (binding.hasErrors()) throw new HistoryProblem(422, "Confira a decisão, os identificadores, as versões e a data.");
        service.decide(batch, id, decision);
        return redirect("/imports/" + batch + "/items/" + id);
    }
    private static RedirectView redirect(String path) {
        var view = new RedirectView(path, true); view.setStatusCode(HttpStatus.SEE_OTHER); return view;
    }
}
