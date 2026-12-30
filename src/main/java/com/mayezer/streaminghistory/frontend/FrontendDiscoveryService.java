package com.mayezer.streaminghistory.frontend;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.availability.AvailabilityData;
import com.mayezer.streaminghistory.availability.AvailabilityService;
import com.mayezer.streaminghistory.catalog.CatalogData.Named;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.recommendations.CandidateData.Contribution;
import com.mayezer.streaminghistory.recommendations.CandidateService;
import static com.mayezer.streaminghistory.frontend.FrontendRecommendations.*;

@Service
public class FrontendDiscoveryService {
    private static final int PAGE_SIZE = 25;
    private final CandidateService candidates;
    private final AvailabilityService availability;

    public FrontendDiscoveryService(CandidateService candidates, AvailabilityService availability) {
        this.candidates = candidates;
        this.availability = availability;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FrontendRecommendations recommendations(boolean rewatch, int page) {
        if (page < 0 || page > 1_000_000) throw new HistoryProblem(400, "Página inválida.");
        var ranking = rewatch ? candidates.rewatchRecommendations() : candidates.recommendations();
        var pool = ranking.pool();
        // Preserve the global ranking and exclusions. Expand reasons and cache entries only for this page.
        int total = ranking.items().size();
        int start = Math.min(page * PAGE_SIZE, total);
        int end = Math.min(start + PAGE_SIZE, total);
        var selected = ranking.items().subList(start, end);
        var interests = candidates.interests(ranking.strategy());
        var cached = availability.cached(selected.stream().map(item -> item.candidate().snapshot().film().id()).toList());
        var items = selected.stream().map(item -> {
            var candidate = item.candidate();
            var snapshot = candidate.snapshot();
            var film = snapshot.film();
            var metadata = new Metadata(film.sourceTitle(), film.year(), film.runtimeMinutes(), film.description(),
                    film.genres().stream().map(FrontendDiscoveryService::feature).toList(),
                    film.directors().stream().map(FrontendDiscoveryService::feature).toList(), film.revision(),
                    snapshot.fetchedAt(), snapshot.expiresAt(), !snapshot.expiresAt().isAfter(pool.generatedAt()));
            var totals = item.contributions().stream().collect(Collectors.groupingBy(Contribution::block,
                    LinkedHashMap::new, Collectors.summingDouble(Contribution::value))).entrySet().stream()
                    .map(e -> new Block(e.getKey(), e.getValue())).toList();
            var reasons = item.reasons().stream().map(reason -> new Reason(reason.block(), feature(reason.feature()),
                    reason.movieId(), reason.title(), reason.ratingLabel(), reason.scoreTenths() != null,
                    reason.viewings(), reason.value())).toList();
            var modelReasons = item.modelContributions().stream().map(reason ->
                    new ModelReason(reason.block(), feature(reason.feature()), reason.value())).toList();
            return new Item(film.id(), candidate.localId(), film.title(), candidate.ratingLabel(), item.score(), item.rawPosition(),
                    totals, reasons, modelReasons, interests.containsKey(film.id()), metadata, cached(cached.get(film.id())));
        }).toList();
        var status = ranking.modelStatus();
        var model = status == null ? null : new Model(status.state(), status.message(), status.version(), status.activatedAt(),
                status.intercept(), List.of("ACTIVE", "UPDATING").contains(status.state()));
        var automatic = candidates.automaticStatus();
        var learning = new Learning(automatic.enabled(), automatic.state(), automatic.message(), automatic.updatedAt());
        return new FrontendRecommendations(rewatch, ranking.mode().name(), ranking.strategy(), model, learning, Pool.from(pool), ranking.diversity(), items,
                page, total, end < total,
                interests.size(), candidates.enabled(), candidates.running());
    }

    private static Feature feature(Named named) { return new Feature(named.id(), named.label()); }

    private static Availability cached(AvailabilityData.View view) {
        var entry = view.cache();
        var result = entry == null ? null : entry.result();
        var offers = result == null ? List.<Offer>of() : result.offers().stream()
                .map(offer -> new Offer(offer.service(), offer.modality().label(), offer.addon())).toList();
        return new Availability(view.enabled(), view.stale(), view.warning(), result != null,
                result != null && result.imdbId() != null, offers, entry == null ? null : entry.fetchedAt(),
                entry == null ? null : entry.expiresAt(), entry == null ? null : entry.attemptedAt());
    }
}
