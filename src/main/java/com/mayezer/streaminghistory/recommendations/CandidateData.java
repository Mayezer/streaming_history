package com.mayezer.streaminghistory.recommendations;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.mayezer.streaminghistory.catalog.CatalogData.Snapshot;

public final class CandidateData {
    private CandidateData() {}
    public record Candidate(Snapshot snapshot, UUID localId) {}
    public record Refresh(Instant attemptedAt, Instant succeededAt, String errorCode) {}
    public record Pool(List<Candidate> items, int total, long unresolved, Refresh refresh, Instant generatedAt) {}
}
