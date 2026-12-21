package com.mayezer.streaminghistory.availability;

import java.time.Instant;
import java.util.List;

public final class AvailabilityData {
    private AvailabilityData() {}

    public enum Modality {
        SUBSCRIPTION("Assinatura"), RENT("Aluguel"), BUY("Compra"), FREE("Gratuito"), ADDON("Assinatura adicional"), ADS("Com anúncios");
        private final String label;
        Modality(String label) { this.label = label; }
        public String label() { return label; }
    }
    public record Offer(String service, Modality modality, String addon, String link, Instant expiresAt) {}
    public record Result(String imdbId, List<Offer> offers) {}
    public record Entry(Result result, Instant fetchedAt, Instant expiresAt, Instant attemptedAt, String errorCode) {}
    public record View(Entry cache, String warning, boolean enabled, boolean stale) {}
}
