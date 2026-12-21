package com.mayezer.streaminghistory.recommendations;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.view.RedirectView;

@Controller
public class CandidateController {
    private final CandidateService candidates;
    public CandidateController(CandidateService candidates) { this.candidates = candidates; }

    @GetMapping("/recommendations")
    String list(Model model) {
        var ranking = candidates.recommendations();
        model.addAttribute("pool", ranking.pool());
        model.addAttribute("ranking", ranking);
        model.addAttribute("running", candidates.running());
        model.addAttribute("enabled", candidates.enabled());
        return "recommendations";
    }

    @PostMapping("/recommendations/refresh")
    RedirectView refresh() {
        candidates.refresh();
        return redirect("/recommendations");
    }

    @GetMapping("/recommendations/feedback")
    String feedback(@RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("feedback", candidates.feedback(page));
        return "recommendation-feedback";
    }

    @PostMapping("/recommendations/{id}/feedback")
    RedirectView dismiss(@PathVariable String id, @RequestParam(required = false) Long version) {
        candidates.dismiss(id, version);
        return redirect("/recommendations");
    }

    @PostMapping("/movies/{id}/feedback/delete")
    RedirectView undo(@PathVariable UUID id, @RequestParam(required = false) Long version) {
        candidates.undoFeedback(id, version);
        return redirect("/recommendations/feedback");
    }

    private static RedirectView redirect(String path) {
        var view = new RedirectView(path, true);
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return view;
    }
}
