package com.mayezer.streaminghistory.media;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class TrailerImportTest {
    static final String ROW = """
            {"movieId":"18000000-0000-0000-0000-000000000001","externalId":"Q9900801","filmTitle":"Filme fictício",
            "filmYear":1999,"videoId":"abcdefghijk","title":"Fictional trailer","channel":"Fictional publisher",
            "language":"en","kind":"TRAILER","official":null,"checkedAt":"2026-12-01T12:00:00Z","reviewed":true}
            """;
    static byte[] manifest(String rows) {
        return ("{\"format\":\"reviewed-youtube-trailers/v1\",\"entries\":[" + rows + "]}").getBytes(StandardCharsets.UTF_8);
    }
    @Test void keepsReviewedIdentityProvenanceUnknownOfficialAndEnglish() {
        var entries = TrailerImport.entries(manifest(ROW));
        assertThat(entries).hasSize(1);
        assertThat(entries.getFirst().link().official()).isNull();
        assertThat(entries.getFirst().link().language()).isEqualTo("en");
        assertThat(entries.getFirst().filmYear()).isEqualTo(1999);
        assertThat(TrailerImport.entries(manifest(ROW.replace("1999", "null"))).getFirst().filmYear()).isNull();
    }
    @ParameterizedTest @ValueSource(strings = {"movie", "video", "review", "language", "kind", "official", "future", "field", "control", "year", "duplicate"})
    void rejectsUnreviewedOrMalformedMaterial(String change) {
        String row = switch (change) {
            case "movie" -> ROW.replace("18000000-0000-0000-0000-000000000001", "18000000-0-0-0-1");
            case "video" -> ROW.replace("abcdefghijk", "https://evil.invalid");
            case "review" -> ROW.replace("\"reviewed\":true", "\"reviewed\":false");
            case "language" -> ROW.replace("\"en\"", "\"es\"");
            case "kind" -> ROW.replace("TRAILER", "FULL_FILM");
            case "official" -> ROW.replace("\"official\":null", "\"official\":\"yes\"");
            case "year" -> ROW.replace("1999", "4294969295");
            case "future" -> ROW.replace("2026-12-01", "2099-12-01");
            case "field" -> ROW.replace("\"reviewed\":true", "\"reviewed\":true,\"html\":\"<iframe>\"");
            case "control" -> ROW.replace("Fictional publisher", "Fictional\\nPublisher");
            default -> ROW + "," + ROW;
        };
        assertThatThrownBy(() -> TrailerImport.entries(manifest(row))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsOversizeAndDuplicateJsonProperties() {
        assertThatThrownBy(() -> TrailerImport.entries(new byte[2_000_001])).isInstanceOf(IllegalArgumentException.class);
        String valid = new String(manifest(ROW), StandardCharsets.UTF_8);
        assertThatThrownBy(() -> TrailerImport.entries((valid + "{}").getBytes(StandardCharsets.UTF_8))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> TrailerImport.entries(manifest(ROW.replace("\"reviewed\":true", "\"reviewed\":false,\"reviewed\":true"))))
                .isInstanceOf(RuntimeException.class);
    }
}
