package com.mayezer.streaminghistory.frontend;

import java.util.UUID;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import com.mayezer.streaminghistory.catalog.CatalogService;
import com.mayezer.streaminghistory.recommendations.CandidateService;
import com.mayezer.streaminghistory.availability.AvailabilityService;
import com.mayezer.streaminghistory.media.PosterService;
import com.mayezer.streaminghistory.media.SynopsisService;
import com.mayezer.streaminghistory.history.HistoryProblem;

@RestController
@RequestMapping("/api/frontend")
public class FrontendCatalogController {
    private final FrontendCatalogService forms;
    private final CatalogService catalog;
    private final AvailabilityService availability;
    private final CandidateService candidates;
    private final PosterService posters;
    private final SynopsisService synopses;
    public FrontendCatalogController(FrontendCatalogService forms, CatalogService catalog, AvailabilityService availability,
            CandidateService candidates, PosterService posters, SynopsisService synopses) {
        this.forms = forms; this.catalog = catalog; this.availability = availability; this.candidates = candidates;
        this.posters = posters;
        this.synopses = synopses;
    }
    @GetMapping("/catalog/update")
    FrontendCatalog.Pool pool(CsrfToken token) { return forms.pool(csrf(token)); }
    @PostMapping(value = "/catalog/update", consumes = "application/x-www-form-urlencoded")
    FrontendCatalog.Pool refreshPool(@RequestParam(defaultValue = "ALL") String scope,
            @RequestParam(defaultValue = "false") boolean restart, CsrfToken token) {
        candidates.refresh(scope, restart); return forms.pool(csrf(token));
    }
    @GetMapping("/catalog/search")
    FrontendCatalog.Search search(@RequestParam(defaultValue = "") String title, @RequestParam(required = false) Integer year,
            @RequestParam(defaultValue = "0") int page, @RequestParam(required = false) UUID movieId, CsrfToken token) {
        return forms.search(title, year, page, movieId, csrf(token), null);
    }
    @PostMapping(value = "/catalog/search", consumes = "application/x-www-form-urlencoded")
    FrontendCatalog.Search lookup(@RequestParam String title, @RequestParam(required = false) Integer year,
            @RequestParam(defaultValue = "0") int page, @RequestParam(required = false) UUID movieId, CsrfToken token) {
        forms.search(title, year, page, movieId, csrf(token), null); // Validate context before any provider call.
        var result = catalog.search(title, year, page);
        return forms.search(title, year, page, movieId, csrf(token), result);
    }
    @GetMapping("/catalog/{id}")
    FrontendCatalog.Detail detail(@PathVariable String id, @RequestParam(required = false) UUID movieId, CsrfToken token) {
        return forms.detail(id, movieId, csrf(token), null);
    }
    @GetMapping("/movies/{id}/catalog")
    FrontendCatalog.Detail movie(@PathVariable UUID id, CsrfToken token) { return forms.movie(id, csrf(token)); }
    @PostMapping(value = "/catalog/{id}/refresh", consumes = "application/x-www-form-urlencoded")
    FrontendCatalog.Detail refresh(@PathVariable String id, @RequestParam(required = false) UUID movieId, CsrfToken token) {
        forms.detail(id, movieId, csrf(token), null);
        var refreshed = catalog.detail(id, true); // No surrounding database transaction during HTTP.
        if (refreshed.warning() == null) {
            try { synopses.refresh(id); }
            catch (HistoryProblem unavailable) { /* Synopsis lookup cannot discard successful metadata. */ }
            try { posters.refresh(id); }
            catch (HistoryProblem unavailable) { /* Artwork keeps its local fallback when lookup is disabled or cooling down. */ }
        }
        return forms.detail(id, movieId, csrf(token), refreshed.warning());
    }
    @PostMapping(value = "/catalog/{id}/select", consumes = "application/x-www-form-urlencoded")
    FrontendMovie.Saved select(@PathVariable String id, @RequestParam(required = false) UUID movieId,
            @RequestParam(defaultValue = "false") boolean confirmed, @RequestParam(required = false) Long revision) {
        return new FrontendMovie.Saved(catalog.selectReviewed(id, movieId, confirmed, revision));
    }
    @GetMapping("/recommendations/{id}/availability")
    FrontendCatalog.Availability availability(@PathVariable String id, CsrfToken token) { return forms.availability(id, csrf(token)); }
    @PostMapping(value = "/recommendations/{id}/availability", consumes = "application/x-www-form-urlencoded")
    FrontendCatalog.Availability lookupAvailability(@PathVariable String id, CsrfToken token) {
        return FrontendCatalogService.availability(id, availability.lookup(id), csrf(token));
    }
    private static FrontendMovie.Csrf csrf(CsrfToken token) { return new FrontendMovie.Csrf(token.getHeaderName(), token.getToken()); }
}
