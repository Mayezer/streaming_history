package com.mayezer.streaminghistory.availability;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.mayezer.streaminghistory.catalog.CatalogRepository;
import com.mayezer.streaminghistory.catalog.WikidataClient;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.availability.AvailabilityData.*;

@Service
public class AvailabilityService {
    private final AvailabilityRepository repository;
    private final CatalogRepository catalog;
    private final WikidataClient wikidata;
    private final StreamingAvailabilityClient client;
    private final boolean catalogEnabled;
    private final Clock clock;

    @Autowired
    public AvailabilityService(AvailabilityRepository repository, CatalogRepository catalog, WikidataClient wikidata,
            StreamingAvailabilityClient client, @Value("${catalog.enabled:true}") boolean catalogEnabled) {
        this(repository, catalog, wikidata, client, catalogEnabled, Clock.systemUTC());
    }
    AvailabilityService(AvailabilityRepository repository, CatalogRepository catalog, WikidataClient wikidata,
            StreamingAvailabilityClient client, boolean catalogEnabled, Clock clock) {
        this.repository = repository;
        this.catalog = catalog;
        this.wikidata = wikidata;
        this.client = client;
        this.catalogEnabled = catalogEnabled;
        this.clock = clock;
    }

    public Map<String, View> cached(List<String> ids) {
        var entries = repository.cached(ids);
        Map<String, View> views = new LinkedHashMap<>();
        for (String id : ids) views.put(id, view(entries.get(id), null));
        return views;
    }

    public View local(String id) {
        requireFilm(id);
        return cached(List.of(id)).get(id);
    }

    public synchronized View lookup(String id) {
        requireFilm(id);
        Entry entry = repository.cached(List.of(id)).get(id);
        if (entry != null && entry.result() != null && entry.errorCode() == null && entry.expiresAt().isAfter(clock.instant())) return view(entry, null);
        if (!client.enabled() || !catalogEnabled) return view(entry, "Consulta externa desativada ou sem chave configurada. Informação atual desconhecida.");
        if (entry != null && entry.attemptedAt().plusSeconds(60).isAfter(clock.instant())) {
            return view(entry, "Aguarde um minuto antes de repetir a consulta deste filme.");
        }
        try {
            var imdb = wikidata.imdbId(id);
            Result result = imdb.isPresent() ? client.lookup(imdb.get()) : new Result(null, List.of());
            Instant now = clock.instant();
            result = new Result(result.imdbId(), result.offers().stream()
                    .filter(offer -> offer.expiresAt() == null || offer.expiresAt().isAfter(now)).toList());
            Instant expiry = result.offers().stream().map(Offer::expiresAt).filter(java.util.Objects::nonNull)
                    .filter(time -> time.isAfter(now)).min(Instant::compareTo).orElse(now.plusSeconds(86400));
            if (expiry.isAfter(now.plusSeconds(86400))) expiry = now.plusSeconds(86400);
            repository.save(id, new Entry(result, now, expiry, now, null));
        } catch (HistoryProblem problem) {
            repository.save(id, new Entry(null, null, null, clock.instant(), "SOURCE_UNAVAILABLE"));
            return view(repository.cached(List.of(id)).get(id), problem.getMessage());
        }
        return view(repository.cached(List.of(id)).get(id), null);
    }

    private View view(Entry entry, String warning) {
        if (warning == null && entry != null && entry.errorCode() != null) warning = "A última consulta falhou. Informação atual desconhecida; dados anteriores preservados.";
        boolean stale = entry != null && entry.result() != null && (entry.errorCode() != null || !entry.expiresAt().isAfter(clock.instant()));
        return new View(entry, warning, client.enabled() && catalogEnabled, stale);
    }
    private void requireFilm(String id) {
        if (id == null || !id.matches("Q[1-9][0-9]{0,14}")) throw new HistoryProblem(400, "Identificador Wikidata inválido.");
        if (catalog.snapshot(id).isEmpty()) throw new HistoryProblem(404, "Consulte primeiro o filme no catálogo local.");
    }
}
