package com.mayezer.streaminghistory.frontend;

import java.util.UUID;

import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import com.mayezer.streaminghistory.history.HistoryData.ViewingForm;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryService;

@RestController
@RequestMapping("/api/frontend")
public class FrontendMovieController {
    private final FrontendMovieService service;
    private final HistoryService history;

    public FrontendMovieController(FrontendMovieService service, HistoryService history) {
        this.service = service;
        this.history = history;
    }

    @GetMapping("/movies/new")
    FrontendMovie.NewMovie newMovie(CsrfToken token) {
        return new FrontendMovie.NewMovie(UUID.randomUUID(), csrf(token));
    }

    @GetMapping("/movies/{id}")
    FrontendMovie movie(@PathVariable UUID id, @RequestParam(defaultValue = "0") int page) {
        return service.movie(id, page);
    }

    @PostMapping(value = "/movies", consumes = "application/x-www-form-urlencoded")
    FrontendMovie.Saved create(@RequestParam UUID commandId, @RequestParam String title,
            @RequestParam(required = false) String year) {
        Integer parsed;
        try { parsed = year == null || year.isBlank() ? null : Integer.valueOf(year); }
        catch (NumberFormatException invalid) { throw new HistoryProblem(422, "Ano: informe um número inteiro válido."); }
        return new FrontendMovie.Saved(history.createMovie(commandId, title, parsed));
    }

    @GetMapping("/viewings/new")
    FrontendMovie.Form newViewing(@RequestParam UUID movieId, CsrfToken token) {
        return service.newViewing(movieId, csrf(token));
    }

    @GetMapping({"/viewings/{id}/edit", "/viewings/{id}/delete"})
    FrontendMovie.Form viewing(@PathVariable UUID id, CsrfToken token) {
        return service.existingViewing(id, csrf(token));
    }

    @PostMapping(value = "/viewings", consumes = "application/x-www-form-urlencoded")
    FrontendMovie.Saved add(@ModelAttribute ViewingForm form, BindingResult binding) {
        validate(binding);
        UUID event = history.add(form);
        return new FrontendMovie.Saved(history.viewing(event).movieId());
    }

    @PostMapping(value = "/viewings/{id}/edit", consumes = "application/x-www-form-urlencoded")
    FrontendMovie.Saved edit(@PathVariable UUID id, @ModelAttribute ViewingForm form, BindingResult binding) {
        validate(binding);
        return new FrontendMovie.Saved(history.edit(id, form));
    }

    @PostMapping(value = "/viewings/{id}/delete", consumes = "application/x-www-form-urlencoded")
    FrontendMovie.Saved delete(@PathVariable UUID id, @RequestParam Long version,
            @RequestParam(defaultValue = "false") boolean confirmed) {
        return new FrontendMovie.Saved(history.delete(id, version, confirmed));
    }

    private static FrontendMovie.Csrf csrf(CsrfToken token) {
        return new FrontendMovie.Csrf(token.getHeaderName(), token.getToken());
    }

    private static void validate(BindingResult binding) {
        if (binding.hasErrors()) throw new HistoryProblem(422, "Campos inválidos: confira data, hora, precisão e números.");
    }
}
