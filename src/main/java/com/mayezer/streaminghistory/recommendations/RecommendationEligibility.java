package com.mayezer.streaminghistory.recommendations;

import com.mayezer.streaminghistory.catalog.CatalogData.ProductionCountries;

public enum RecommendationEligibility {
    ELIGIBLE(Status.ELIGIBLE),
    EXCLUDED_PRODUCTION_COUNTRY(Status.BLOCKED),
    MISSING_COUNTRY(Status.PENDING_METADATA),
    INCOMPLETE_COUNTRY(Status.PENDING_METADATA),
    BEFORE_MIN_YEAR(Status.BLOCKED),
    MISSING_YEAR(Status.PENDING_METADATA),
    CONFLICTING_METADATA(Status.PENDING_METADATA);

    public static final int MIN_YEAR = 1985;
    public enum Status { ELIGIBLE, BLOCKED, PENDING_METADATA }
    public final Status status;

    RecommendationEligibility(Status status) { this.status = status; }

    public static RecommendationEligibility country(ProductionCountries countries) {
        if (countries == null || countries.ids() == null || countries.ids().isEmpty()) return MISSING_COUNTRY;
        if (countries.ids().contains("Q668")) return EXCLUDED_PRODUCTION_COUNTRY;
        if (!countries.complete() || countries.ids().stream().anyMatch(id -> id == null || !id.matches("Q[1-9][0-9]{0,14}")))
            return INCOMPLETE_COUNTRY;
        return ELIGIBLE;
    }

    public static RecommendationEligibility assess(Integer catalogYear, Integer personalYear) {
        if (catalogYear == null || catalogYear < 1 || catalogYear > 9999) return MISSING_YEAR;
        if (personalYear != null && !personalYear.equals(catalogYear)) return CONFLICTING_METADATA;
        return catalogYear < MIN_YEAR ? BEFORE_MIN_YEAR : ELIGIBLE;
    }
}
