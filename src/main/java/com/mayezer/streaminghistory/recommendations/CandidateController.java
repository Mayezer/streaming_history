package com.mayezer.streaminghistory.recommendations;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.servlet.view.RedirectView;
import com.mayezer.streaminghistory.availability.AvailabilityService;

@Controller
public class CandidateController {
    private final CandidateService candidates;
    private final AvailabilityService availability;
    public CandidateController(CandidateService candidates, AvailabilityService availability) {
        this.candidates = candidates;
        this.availability = availability;
    }

    @GetMapping("/recommendations")
    String list(Model model) {
        var ranking = candidates.recommendations();
        model.addAttribute("pool", ranking.pool());
        model.addAttribute("ranking", ranking);
        model.addAttribute("running", candidates.running());
        model.addAttribute("enabled", candidates.enabled());
        model.addAttribute("availability", availability.cached(ranking.items().stream()
                .map(item -> item.candidate().snapshot().film().id()).toList()));
        return "recommendations";
    }

    @GetMapping("/recommendations/{id}/availability")
    String availability(@PathVariable String id, Model model) {
        model.addAttribute("id", id);
        model.addAttribute("availability", availability.local(id));
        return "availability";
    }

    @PostMapping("/recommendations/{id}/availability")
    String lookup(@PathVariable String id, @RequestHeader(name = "X-Availability-Fragment", defaultValue = "false") boolean fragment, Model model) {
        model.addAttribute("id", id);
        model.addAttribute("availability", availability.lookup(id));
        return fragment ? "availability-fragments :: availability(id=${id}, availability=${availability})" : "availability";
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
