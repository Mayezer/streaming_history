package com.mayezer.streaminghistory.recommendations;

import java.util.UUID;
import java.time.LocalDate;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseBody;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import org.springframework.web.servlet.view.RedirectView;
import com.mayezer.streaminghistory.availability.AvailabilityService;
import com.mayezer.streaminghistory.ratings.PersonalRating.Reaction;

@Controller
public class CandidateController {
    private final CandidateService candidates;
    private final AvailabilityService availability;
    private final RecommendationRatingService ratings;
    public CandidateController(CandidateService candidates, AvailabilityService availability, RecommendationRatingService ratings) {
        this.candidates = candidates;
        this.availability = availability;
        this.ratings = ratings;
    }

    @GetMapping("/recommendations")
    String list(Model model) {
        return list(false, 0, model);
    }

    @GetMapping("/recommendations/rewatch")
    String rewatch(@RequestParam(defaultValue = "0") int page, Model model) { return list(true, page, model); }

    @GetMapping("/recommendations/comparison")
    String comparison(Model model) {
        model.addAttribute("comparison", candidates.comparison());
        return "recommendation-comparison";
    }

    private String list(boolean rewatch, int page, Model model) {
        if (page < 0 || page > 1_000_000) throw new HistoryProblem(400, "Página inválida.");
        var ranking = rewatch ? candidates.rewatchRecommendations() : candidates.recommendations();
        model.addAttribute("hasNext", rewatch && (long) (page + 1) * 25 < ranking.items().size());
        if (rewatch) ranking = new Ranking(ranking.pool(), ranking.items().stream().skip((long) page * 25).limit(25).toList(),
                ranking.mode(), ranking.strategy(), ranking.modelStatus());
        model.addAttribute("rewatch", rewatch);
        model.addAttribute("page", page);
        model.addAttribute("autoLearning", candidates.automaticStatus());
        model.addAttribute("pool", ranking.pool());
        model.addAttribute("ranking", ranking);
        model.addAttribute("interests", candidates.interests(ranking.strategy()));
        model.addAttribute("running", candidates.running());
        model.addAttribute("enabled", candidates.enabled());
        model.addAttribute("availability", availability.cached(ranking.items().stream()
                .map(item -> item.candidate().snapshot().film().id()).toList()));
        return "recommendations";
    }

    @GetMapping("/recommendations/learning")
    @ResponseBody
    AutomaticStatus learning() { return candidates.automaticStatus(); }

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

    @PostMapping("/recommendations/{id}/interest")
    RedirectView interest(@PathVariable String id, @RequestParam String strategy,
            @RequestParam(defaultValue = "false") boolean rewatch) {
        if (rewatch) candidates.markInterest(id, strategy, true); else candidates.markInterest(id, strategy);
        return redirect(rewatch ? "/recommendations/rewatch" : "/recommendations");
    }

    @PostMapping("/recommendations/{id}/interest/delete")
    RedirectView undoInterest(@PathVariable String id, @RequestParam String strategy, @RequestParam UUID interestId,
            @RequestParam(defaultValue = "false") boolean rewatch) {
        candidates.undoInterest(id, strategy, interestId);
        return redirect(rewatch ? "/recommendations/rewatch" : "/recommendations");
    }

    @GetMapping("/recommendations/{id}/rating")
    String rating(@PathVariable String id, @RequestParam(defaultValue = "false") boolean rewatch, Model model) {
        model.addAttribute("form", ratings.form(id));
        model.addAttribute("reactions", Reaction.values());
        model.addAttribute("rewatch", rewatch);
        return "recommendation-rating";
    }

    @PostMapping("/recommendations/{id}/rating")
    RedirectView saveRating(@PathVariable String id, @RequestParam String score,
            @RequestParam(required = false) Long version,
            @RequestParam(defaultValue = "false") boolean rewatch,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        ratings.save(id, score, version, date);
        return redirect(rewatch ? "/recommendations/rewatch" : "/recommendations");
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
