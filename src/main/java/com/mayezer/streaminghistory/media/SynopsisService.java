package com.mayezer.streaminghistory.media;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import com.mayezer.streaminghistory.catalog.CatalogService;
import com.mayezer.streaminghistory.catalog.WikidataClient;
import com.mayezer.streaminghistory.history.HistoryProblem;

@Service
public class SynopsisService {
    public record View(String state, String text, String language, String sourceTitle, String sourceUrl,
            String license, String licenseUrl, Instant fetchedAt, Instant expiresAt, Instant attemptedAt,
            boolean stale, boolean enabled) {}
    private final CatalogService catalog;
    private final WikidataClient wikidata;
    private final WikipediaSynopsisClient wikipedia;
    private final SynopsisRepository repository;
    private final boolean enabled;
    public SynopsisService(CatalogService catalog, WikidataClient wikidata, WikipediaSynopsisClient wikipedia,
            SynopsisRepository repository, @Value("${media.synopses.enabled:true}") boolean enabled) {
        this.catalog = catalog; this.wikidata = wikidata; this.wikipedia = wikipedia;
        this.repository = repository; this.enabled = enabled;
    }

    private String resolve(String reference) {
        if (reference != null && reference.matches("Q[1-9][0-9]{0,14}")) {
            if (catalog.cachedDetail(reference).isEmpty()) throw new HistoryProblem(404, "Consulte a identidade no catálogo antes de buscar a sinopse.");
            return reference;
        }
        try { return catalog.externalId(UUID.fromString(reference)).orElse(null); }
        catch (IllegalArgumentException | NullPointerException invalid) { throw new HistoryProblem(400, "Identidade de filme inválida."); }
    }

    public View local(String reference) {
        String id = resolve(reference);
        if (id == null) return empty("UNLINKED");
        var found = repository.find(id);
        if (found.isEmpty()) return empty("UNKNOWN");
        var entry = found.get(); var source = entry.synopsis();
        return new View(entry.state(), source == null ? null : source.text(), source == null ? null : source.language(),
                source == null ? null : source.title(), source == null ? null : "https://" + source.language() + ".wikipedia.org/w/index.php?oldid=" + source.revision(),
                source == null ? null : WikipediaSynopsisClient.LICENSE, source == null ? null : WikipediaSynopsisClient.LICENSE_URL,
                entry.fetchedAt(), entry.expiresAt(), entry.attemptedAt(),
                source != null && (!entry.expiresAt().isAfter(Instant.now()) || !entry.state().equals("READY")), available());
    }

    public synchronized View refresh(String reference) {
        String id = resolve(reference);
        if (id == null) return empty("UNLINKED");
        if (!available()) throw new HistoryProblem(503, "Consulta de sinopses desativada. O texto local continua disponível.");
        var existing = repository.find(id);
        if (existing.isPresent() && existing.get().attemptedAt().plusSeconds(60).isAfter(Instant.now()))
            throw new HistoryProblem(429, "Aguarde um minuto antes de consultar a sinopse novamente.");
        String state = "MISSING";
        try {
            for (var article : wikidata.wikipediaPages(id)) {
                var source = wikipedia.fetch(id, article);
                if (source.isPresent()) { repository.save(id, source.get()); return local(reference); }
            }
        } catch (WikipediaSynopsisClient.Unlicensed unlicensed) { state = "UNLICENSED"; }
        catch (IOException | HistoryProblem unavailable) { state = "UNAVAILABLE"; }
        repository.state(id, state);
        return local(reference);
    }

    private boolean available() { return enabled && catalog.enabled(); }
    private View empty(String state) { return new View(state, null, null, null, null, null, null, null, null, null, false, available()); }
}
