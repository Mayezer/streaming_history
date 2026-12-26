package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.mayezer.streaminghistory.recommendations.*;
import static com.mayezer.streaminghistory.frontend.FrontendControls.*;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class FrontendControlService {
    private final ModelService models;
    private final TrainingService training;
    private final CandidateService candidates;
    public FrontendControlService(ModelService models, TrainingService training, CandidateService candidates) {
        this.models = models; this.training = training; this.candidates = candidates;
    }
    public ModelForm model(FrontendMovie.Csrf csrf) {
        var automatic = models.automaticStatus();
        return new ModelForm(model(models.status()), new Learning(automatic.enabled(), automatic.state(),
                automatic.message(), automatic.version(), automatic.updatedAt()), Instant.now(), csrf);
    }
    public Training training(FrontendMovie.Csrf csrf) {
        var data = training.snapshot(); var c = data.coverage();
        return new Training(new Coverage(c.personalMovies(), c.rated(), c.zeroRatings(), c.unratedViewed(),
                c.ratedWithoutIdentity(), c.ratedWithoutMetadata(), c.ratedWithoutFeatures(), c.missingGenres(),
                c.missingDirectors(), c.staleMetadata(), c.eligibleLabels(), c.poolMovies(), c.eligibleCandidates(),
                c.ratingDistribution()), data.inputs().unresolvedImports(), data.split().train().size(),
                data.split().validation().size(), data.split().test().size(), data.blockers(), data.protocol().version(),
                data.protocol().limitations(), data.generatedAt(), csrf);
    }
    public Comparison comparison() {
        var data = candidates.comparison(); var p = data.pool(); var r = p.refresh();
        var pool = new FrontendRecommendations.Pool(p.total(), p.items().size(), p.unresolved(),
                r == null ? null : new FrontendRecommendations.Refresh(r.attemptedAt(), r.succeededAt(), r.errorCode() != null),
                r != null && r.succeededAt() != null && !r.succeededAt().plusSeconds(86400).isAfter(p.generatedAt()), p.generatedAt());
        return new Comparison(data.activeStrategy(), model(data.modelStatus()), pool, data.strategies().stream().map(s ->
            new Strategy(s.label(), s.version(), s.mode().name(), s.items().stream().map(item -> {
                var snapshot = item.candidate().snapshot(); var f = snapshot.film();
                return new Item(f.id(), f.title(), f.year(), item.score(), Long.toString(f.revision()), snapshot.fetchedAt(),
                        snapshot.expiresAt(), !snapshot.expiresAt().isAfter(p.generatedAt()));
            }).toList(), s.sharedWithContent(), s.genres(), s.directors(), s.withoutGenres(), s.withoutDirectors())).toList());
    }
    private static Model model(CandidateData.ModelStatus s) {
        return s == null ? null : new Model(s.state(), s.message(), s.version(), s.activatedAt(), s.trainingCount(),
                metric(s.validation()), metric(s.test()), List.of("ACTIVE", "UPDATING").contains(s.state()));
    }
    private static Metric metric(CandidateData.ModelMetrics m) { return m == null ? null : new Metric(m.count(), m.mae(), m.meanMae()); }
}
