package com.mayezer.streaminghistory.ratings;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.view.RedirectView;

@Controller
public class RatingController {
    private final RatingService service;

    public RatingController(RatingService service) { this.service = service; }

    @PostMapping("/movies/{id}/rating")
    RedirectView save(@PathVariable UUID id, @RequestParam String score,
            @RequestParam(required = false) Long version) {
        service.save(id, score, version);
        return redirect(id);
    }

    @PostMapping("/movies/{id}/rating/delete")
    RedirectView delete(@PathVariable UUID id, @RequestParam(required = false) Long version) {
        service.delete(id, version);
        return redirect(id);
    }

    private static RedirectView redirect(UUID id) {
        RedirectView view = new RedirectView("/movies/" + id, true);
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return view;
    }
}
