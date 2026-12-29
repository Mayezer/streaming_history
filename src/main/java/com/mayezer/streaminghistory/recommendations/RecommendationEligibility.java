package com.mayezer.streaminghistory.recommendations;

public enum RecommendationEligibility {
    ELIGIBLE(Status.ELIGIBLE),
    BEFORE_MIN_YEAR(Status.BLOCKED),
    MISSING_YEAR(Status.PENDING_METADATA),
    CONFLICTING_METADATA(Status.PENDING_METADATA);

    public static final int MIN_YEAR = 1985;
    public enum Status { ELIGIBLE, BLOCKED, PENDING_METADATA }
    public final Status status;

    RecommendationEligibility(Status status) { this.status = status; }

    public static RecommendationEligibility assess(Integer catalogYear, Integer personalYear) {
        if (catalogYear == null || catalogYear < 1 || catalogYear > 9999) return MISSING_YEAR;
        if (personalYear != null && !personalYear.equals(catalogYear)) return CONFLICTING_METADATA;
        return catalogYear < MIN_YEAR ? BEFORE_MIN_YEAR : ELIGIBLE;
    }
}
