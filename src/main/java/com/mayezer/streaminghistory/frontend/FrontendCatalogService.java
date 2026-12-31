package com.mayezer.streaminghistory.frontend;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.mayezer.streaminghistory.availability.AvailabilityData;
import com.mayezer.streaminghistory.availability.AvailabilityService;
import com.mayezer.streaminghistory.catalog.CatalogData;
import com.mayezer.streaminghistory.catalog.CatalogService;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.recommendations.CandidateRepository;
import com.mayezer.streaminghistory.recommendations.CandidateService;
import static com.mayezer.streaminghistory.frontend.FrontendCatalog.*;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class FrontendCatalogService {
    private final CatalogService catalog;
    private final HistoryService history;
    private final AvailabilityService availability;
    private final CandidateRepository candidates;
    private final CandidateService discovery;
    private final com.mayezer.streaminghistory.catalog.CatalogIngestionRepository ingestion;
    private final com.mayezer.streaminghistory.recommendations.GenrePreferenceService preferences;
    public FrontendCatalogService(CatalogService catalog, HistoryService history, AvailabilityService availability,
            CandidateRepository candidates, CandidateService discovery,
            com.mayezer.streaminghistory.catalog.CatalogIngestionRepository ingestion,
            com.mayezer.streaminghistory.recommendations.GenrePreferenceService preferences) {
        this.catalog = catalog; this.history = history; this.availability = availability;
        this.candidates = candidates; this.discovery = discovery;
        this.ingestion = ingestion; this.preferences = preferences;
    }
    public Pool pool(FrontendMovie.Csrf csrf) {
        var pool = candidates.pool(); var refresh = pool.refresh();
        return new Pool(pool.total(), discovery.enabled(), discovery.running(), refresh == null ? null : refresh.attemptedAt(),
                refresh == null ? null : refresh.succeededAt(), refresh != null && refresh.errorCode() != null,
                refresh != null && refresh.succeededAt() != null && !refresh.succeededAt().plusSeconds(86400).isAfter(pool.generatedAt()),
                pool.generatedAt(), csrf, ingestion.recent(), ingestion.coverage(), preferences.state().options());
    }
    public Search search(String title, Integer year, int page, UUID target, FrontendMovie.Csrf csrf, CatalogData.Results response) {
        var cached = catalog.cachedSearch(title, year, page);
        var result = response != null ? response : cached.orElse(null);
        return new Search(title.strip(), year, page, result != null && result.hasNext(), result != null,
                result == null ? List.of() : result.items().stream().map(FrontendCatalogService::metadata).toList(),
                result == null ? null : result.warning(), catalog.enabled(), target == null ? null : history.movie(target), csrf);
    }
    public Detail detail(String id, UUID target, FrontendMovie.Csrf csrf, String warning) {
        var cached = catalog.cachedDetail(id);
        return new Detail(id, cached.map(FrontendCatalogService::metadata).orElse(null), catalog.localId(id).orElse(null),
                target == null ? null : history.movie(target), catalog.enabled(), warning, csrf);
    }
    public Detail movie(UUID id, FrontendMovie.Csrf csrf) {
        var movie = history.movie(id);
        var external = catalog.externalId(id);
        // A local movie without a link remains a valid, explicitly unassociated work.
        return external.map(externalId -> detail(externalId, id, csrf, null))
                .orElseGet(() -> new Detail(null, null, null, movie, catalog.enabled(), null, csrf));
    }
    public Availability availability(String id, FrontendMovie.Csrf csrf) { return availability(id, availability.local(id), csrf); }
    public static Availability availability(String id, AvailabilityData.View view, FrontendMovie.Csrf csrf) {
        var entry = view.cache(); var result = entry == null ? null : entry.result();
        return new Availability(id, view.enabled(), view.stale(), view.warning(), result != null,
                result != null && result.imdbId() != null,
                result == null ? List.of() : result.offers().stream().map(offer -> new Offer(offer.service(),
                        offer.modality().label(), offer.addon(), safeLink(offer.link()), offer.expiresAt())).toList(),
                entry == null ? null : entry.fetchedAt(), entry == null ? null : entry.expiresAt(),
                entry == null ? null : entry.attemptedAt(), csrf);
    }
    private static String safeLink(String link) {
        if (link == null) return null;
        try {
            var uri = java.net.URI.create(link);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null ? link : null;
        } catch (IllegalArgumentException invalid) { return null; }
    }
    private static Metadata metadata(CatalogData.Snapshot snapshot) {
        var film = snapshot.film();
        return new Metadata(film.id(), film.title(), film.sourceTitle(), film.year(), film.runtimeMinutes(), film.description(),
                film.genres().stream().map(n -> new FrontendRecommendations.Feature(n.id(), n.label())).toList(),
                film.directors().stream().map(n -> new FrontendRecommendations.Feature(n.id(), n.label())).toList(),
                Long.toString(film.revision()), snapshot.fetchedAt(), snapshot.expiresAt(), snapshot.stale());
    }
}
