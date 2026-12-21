package com.mayezer.streaminghistory.recommendations;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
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
        var view = new RedirectView("/recommendations", true);
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return view;
    }
}
