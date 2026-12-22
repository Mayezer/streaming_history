package com.mayezer.streaminghistory.history;

import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.view.RedirectView;

import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.ratings.PersonalRating.Reaction;
import com.mayezer.streaminghistory.catalog.CatalogService;

import static com.mayezer.streaminghistory.history.HistoryData.*;

@Controller
public class HistoryController {
    private final HistoryService service;
    private final RatingService ratings;
    private final CatalogService catalog;

    public HistoryController(HistoryService service, RatingService ratings, CatalogService catalog) {
        this.service = service;
        this.ratings = ratings;
        this.catalog = catalog;
    }

    @GetMapping("/history")
    String history(@ModelAttribute("filter") Filter filter, BindingResult binding, Model model) {
        if (binding.hasErrors()) throw new HistoryProblem(400, "Filtros inválidos: confira datas e números.");
        model.addAttribute("results", service.history(filter));
        model.addAttribute("reactions", Reaction.values());
        return "history";
    }

    @GetMapping("/movies/search")
    String search(@RequestParam(defaultValue = "") String title, @RequestParam(required = false) Integer year,
            @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("title", title);
        model.addAttribute("year", year);
        model.addAttribute("results", service.search(title, year, page));
        return "movies";
    }

    @GetMapping("/movies/new")
    String newMovie() { return "movie-form"; }

    @PostMapping("/movies")
    Object createMovie(@RequestParam String title, @RequestParam(required = false) String year,
            Model model, HttpServletResponse response) {
        model.addAttribute("title", title);
        model.addAttribute("year", year);
        try {
            Integer parsedYear;
            try { parsedYear = year == null || year.isBlank() ? null : Integer.valueOf(year); }
            catch (NumberFormatException ex) { throw new HistoryProblem(422, "Ano: informe um número inteiro válido."); }
            return redirect("/movies/" + service.createMovie(title, parsedYear));
        } catch (HistoryProblem problem) {
            formError(problem, model, response);
            return "movie-form";
        }
    }

    @GetMapping("/movies/{id}")
    String movie(@PathVariable UUID id, @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("movie", service.movie(id));
        model.addAttribute("catalogSnapshot", catalog.local(id).orElse(null));
        model.addAttribute("rating", ratings.rating(id));
        model.addAttribute("reactions", Reaction.values());
        model.addAttribute("summary", service.summary(id));
        model.addAttribute("events", service.viewings(id, page));
        return "movie";
    }

    @GetMapping("/viewings/new")
    String newViewing(@RequestParam UUID movieId, Model model) {
        return viewingForm(ViewingForm.empty(movieId), null, model);
    }

    @GetMapping("/viewings/{id}/edit")
    String editForm(@PathVariable UUID id, Model model) {
        return viewingForm(ViewingForm.from(service.viewing(id)), id, model);
    }

    @PostMapping("/viewings")
    Object add(@ModelAttribute("form") ViewingForm form, BindingResult binding, Model model,
            HttpServletResponse response) {
        if (binding.hasErrors()) {
            formError(new HistoryProblem(422, "Campos inválidos: confira data, hora, precisão e números."), model, response);
            return viewingForm(form, null, model);
        }
        try {
            UUID id = service.add(form);
            return redirect("/movies/" + service.viewing(id).movieId());
        } catch (HistoryProblem problem) {
            formError(problem, model, response);
            return viewingForm(form, null, model);
        }
    }

    @PostMapping("/viewings/{id}/edit")
    Object edit(@PathVariable UUID id, @ModelAttribute("form") ViewingForm form, BindingResult binding,
            Model model, HttpServletResponse response) {
        if (binding.hasErrors()) {
            formError(new HistoryProblem(422, "Campos inválidos: confira data, hora, precisão e números."), model, response);
            return viewingForm(form, id, model);
        }
        try { return redirect("/movies/" + service.edit(id, form)); }
        catch (HistoryProblem problem) {
            formError(problem, model, response);
            return viewingForm(form, id, model);
        }
    }

    @GetMapping("/viewings/{id}/delete")
    String deleteForm(@PathVariable UUID id, Model model) {
        Viewing event = service.viewing(id);
        model.addAttribute("event", event);
        model.addAttribute("movie", service.movie(event.movieId()));
        return "viewing-delete";
    }

    @PostMapping("/viewings/{id}/delete")
    RedirectView delete(@PathVariable UUID id, @RequestParam Long version,
            @RequestParam(defaultValue = "false") boolean confirmed) {
        return redirect("/movies/" + service.delete(id, version, confirmed));
    }

    private String viewingForm(ViewingForm form, UUID id, Model model) {
        if (form.movieId() == null) throw new HistoryProblem(422, "Filme: escolha uma obra local antes de registrar a visualização.");
        if (!model.containsAttribute("form")) model.addAttribute("form", form);
        model.addAttribute("eventId", id);
        model.addAttribute("movie", service.movie(form.movieId()));
        model.addAttribute("precisions", Precision.values());
        model.addAttribute("completions", Completion.values());
        return "viewing-form";
    }

    private static void formError(HistoryProblem problem, Model model, HttpServletResponse response) {
        response.setStatus(problem.status());
        model.addAttribute("message", problem.getMessage());
        model.addAttribute("correlationId", UUID.randomUUID().toString());
    }

    private static RedirectView redirect(String path) {
        RedirectView view = new RedirectView(path, true);
        view.setStatusCode(org.springframework.http.HttpStatus.SEE_OTHER);
        return view;
    }
}
