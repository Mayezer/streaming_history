package com.mayezer.streaminghistory.recommendations;

import java.util.List;
import com.mayezer.streaminghistory.catalog.CatalogData.ProductionCountries;
import org.junit.jupiter.api.Test;
import static com.mayezer.streaminghistory.recommendations.RecommendationEligibility.*;
import static org.assertj.core.api.Assertions.assertThat;

class RecommendationEligibilityTest {
    @Test void missingIncompleteAndIndianProductionEvidenceCannotQualify() {
        assertThat(country(null)).isEqualTo(MISSING_COUNTRY);
        assertThat(country(new ProductionCountries(List.of(), true))).isEqualTo(MISSING_COUNTRY);
        assertThat(country(new ProductionCountries(List.of("Q155"), false))).isEqualTo(INCOMPLETE_COUNTRY);
        assertThat(country(new ProductionCountries(List.of("IN"), true))).isEqualTo(INCOMPLETE_COUNTRY);
        assertThat(country(new ProductionCountries(List.of("Q668"), true))).isEqualTo(EXCLUDED_PRODUCTION_COUNTRY);
        assertThat(country(new ProductionCountries(List.of("Q155", "Q668"), false))).isEqualTo(EXCLUDED_PRODUCTION_COUNTRY);
        assertThat(country(new ProductionCountries(List.of("Q155", "Q30"), true))).isEqualTo(ELIGIBLE);
    }

    @Test void originalYearIsInclusiveAndPersonalDatesCannotOverrideTheCatalog() {
        assertThat(assess(1984, null)).isEqualTo(BEFORE_MIN_YEAR);
        assertThat(BEFORE_MIN_YEAR.status).isEqualTo(Status.BLOCKED);
        assertThat(assess(1985, null)).isEqualTo(ELIGIBLE);
        assertThat(assess(2026, 2026)).isEqualTo(ELIGIBLE);
        assertThat(assess(null, 2026)).isEqualTo(MISSING_YEAR);
        assertThat(assess(0, null)).isEqualTo(MISSING_YEAR);
        assertThat(assess(10000, null)).isEqualTo(MISSING_YEAR);
        assertThat(assess(1984, 1996)).isEqualTo(CONFLICTING_METADATA);
        assertThat(assess(2001, 2002)).isEqualTo(CONFLICTING_METADATA);
        assertThat(MISSING_YEAR.status).isEqualTo(Status.PENDING_METADATA);
        assertThat(CONFLICTING_METADATA.status).isEqualTo(Status.PENDING_METADATA);
    }
}
