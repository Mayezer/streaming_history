package com.mayezer.streaminghistory.catalog;

import java.util.UUID;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.view.RedirectView;

import com.mayezer.streaminghistory.history.HistoryService;

@Controller
public class CatalogController {
    private final CatalogService catalog;
    private final HistoryService history;
    public CatalogController(CatalogService catalog, HistoryService history) {
        this.catalog = catalog;
        this.history = history;
    }
    @GetMapping("/catalog/search")
    String search(@RequestParam(defaultValue = "") String title, @RequestParam(required = false) Integer year,
            @RequestParam(defaultValue = "0") int page, @RequestParam(required = false) UUID movieId, Model model) {
        target(movieId, model);
        model.addAttribute("title", title);
        model.addAttribute("year", year);
        if (!title.isBlank()) model.addAttribute("results", catalog.search(title, year, page));
        return "catalog-search";
    }
    @GetMapping("/catalog/{id}")
    String detail(@PathVariable String id, @RequestParam(required = false) UUID movieId,
            @RequestParam(defaultValue = "false") boolean refresh, Model model) {
        target(movieId, model);
        model.addAttribute("detail", catalog.detail(id, refresh));
        model.addAttribute("localId", catalog.localId(id).orElse(null));
        return "catalog-detail";
    }
    @PostMapping("/catalog/{id}/select")
    RedirectView select(@PathVariable String id, @RequestParam(required = false) UUID movieId,
            @RequestParam(defaultValue = "false") boolean confirmed) {
        UUID local = catalog.select(id, movieId, confirmed);
        RedirectView view = new RedirectView("/movies/" + local, true);
        view.setStatusCode(org.springframework.http.HttpStatus.SEE_OTHER);
        return view;
    }
    private void target(UUID id, Model model) {
        model.addAttribute("targetMovie", id == null ? null : history.movie(id));
    }
}
