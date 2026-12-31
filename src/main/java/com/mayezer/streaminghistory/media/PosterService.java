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
public class PosterService {
    public record View(String state, String url, String sourceUrl, String author, String license, String licenseUrl,
            String kind, Instant fetchedAt, Instant attemptedAt, boolean enabled) {}
    private final CatalogService catalog;
    private final WikidataClient wikidata;
    private final CommonsArtworkClient commons;
    private final PosterRepository repository;
    private final PosterStorage storage;
    private final boolean enabled;

    public PosterService(CatalogService catalog, WikidataClient wikidata, CommonsArtworkClient commons,
            PosterRepository repository, PosterStorage storage, @Value("${media.posters.enabled:true}") boolean enabled) {
        this.catalog = catalog; this.wikidata = wikidata; this.commons = commons; this.repository = repository;
        this.storage = storage; this.enabled = enabled;
    }

    private String resolve(String reference) {
        if (reference.matches("Q[1-9][0-9]{0,14}")) {
            if (catalog.cachedDetail(reference).isEmpty()) throw new HistoryProblem(404, "Consulte a identidade no catálogo antes de buscar a imagem.");
            return reference;
        }
        try { return catalog.externalId(UUID.fromString(reference)).orElse(null); }
        catch (IllegalArgumentException invalid) { throw new HistoryProblem(400, "Identidade de filme inválida."); }
    }

    public View local(String reference) {
        String id = resolve(reference);
        if (id == null) return empty("UNLINKED");
        var found = repository.find(id);
        if (found.isEmpty()) return empty("UNKNOWN");
        var entry = found.get();
        String url = null;
        if (entry.checksum() != null) {
            try { storage.read(entry.checksum()); url = "/api/frontend/posters/assets/" + entry.checksum(); }
            catch (IOException unavailable) { return new View("STORAGE_UNAVAILABLE", null, entry.sourceUrl(), entry.author(), entry.license(),
                    entry.licenseUrl(), entry.kind(), entry.fetchedAt(), entry.attemptedAt(), available()); }
        }
        return new View(entry.state(), url, entry.sourceUrl(), entry.author(), entry.license(), entry.licenseUrl(),
                entry.kind(), entry.fetchedAt(), entry.attemptedAt(), available());
    }

    public synchronized View refresh(String reference) {
        String id = resolve(reference);
        if (id == null) return empty("UNLINKED");
        if (!available()) throw new HistoryProblem(503, "Busca de imagens desativada. Os arquivos locais continuam disponíveis.");
        var existing = repository.find(id);
        if (existing.isPresent() && existing.get().attemptedAt().plusSeconds(60).isAfter(Instant.now()))
            throw new HistoryProblem(429, "Aguarde um minuto antes de consultar a imagem novamente.");
        String state = "MISSING";
        try {
            for (var candidate : wikidata.artwork(id)) {
                try {
                    var source = commons.fetch(candidate.filename());
                    var image = PosterImage.decode(source.bytes());
                    String checksum = LocalPosterStorage.checksum(image.bytes());
                    storage.put(checksum, image.bytes());
                    repository.save(id, checksum, image, candidate.filename(), source, candidate.kind());
                    return local(reference);
                } catch (CommonsArtworkClient.Unlicensed unlicensed) { state = "UNLICENSED"; }
            }
        } catch (IOException | HistoryProblem | tools.jackson.core.JacksonException unavailable) { state = "UNAVAILABLE"; }
        repository.state(id, state, Instant.now());
        return local(reference);
    }

    public byte[] read(String checksum) {
        if (!checksum.matches("[0-9a-f]{64}") || !repository.referenced(checksum)) throw new HistoryProblem(404, "Imagem não encontrada.");
        try { return storage.read(checksum); }
        catch (IOException unavailable) { throw new HistoryProblem(404, "Imagem local indisponível. Consulte a fonte novamente para recuperar."); }
    }

    private boolean available() { return enabled && catalog.enabled(); }
    private View empty(String state) { return new View(state, null, null, null, null, null, null, null, null, available()); }
}
