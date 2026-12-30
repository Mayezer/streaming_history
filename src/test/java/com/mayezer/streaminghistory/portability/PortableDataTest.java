package com.mayezer.streaminghistory.portability;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static org.assertj.core.api.Assertions.*;
import static com.mayezer.streaminghistory.portability.PortableData.*;

class PortableDataTest {
    static ObjectNode empty() {
        var root = JSON.createObjectNode(); root.put("format", LEGACY_FORMAT); root.put("application_version", "test");
        root.put("schema_version", 12); root.put("exported_at", "2026-12-23T12:00:00Z");
        var counts = root.putObject("counts"); var data = root.putObject("data");
        for (var t : TABLES) { counts.put(t.name(), 0); data.putArray(t.name()); }
        return root;
    }
    static ObjectNode movie(ObjectNode root) {
        var row = ((tools.jackson.databind.node.ArrayNode) root.path("data").path("movie")).addObject();
        row.put("id", UUID.randomUUID().toString()); row.put("user_title", "Filme fictício"); row.putNull("user_year");
        row.put("created_at", Instant.EPOCH.toString()); row.put("updated_at", Instant.EPOCH.toString()); row.put("version", 2);
        root.withObject("counts").put("movie", root.path("data").path("movie").size()); return row;
    }
    static byte[] bytes(ObjectNode root) { return JSON.writeValueAsBytes(root); }

    @Test void versionedUtf8AndExactColumnsRoundTrip() {
        var root = empty(); movie(root);
        assertThat(read(bytes(root))).isEqualTo(root);
    }
    @Test void currentSchemaRequiresACompleteCanonicalPreferenceProfile() {
        var root = empty(); root.put("format", FORMAT).put("schema_version", SCHEMA);
        root.putObject("scope").put("partial", true).put("retained", 0).put("excluded", 0).put("pending", 0);
        root.set("preferences", JSON.valueToTree(com.mayezer.streaminghistory.recommendations.GenreProfile.INITIAL));
        assertThat(read(bytes(root))).isEqualTo(root);
        var missing = root.deepCopy(); missing.remove("preferences");
        assertThatThrownBy(() -> read(bytes(missing))).isInstanceOf(HistoryProblem.class);
        var bad = root.deepCopy(); ((ObjectNode) bad.path("preferences")).put("version", "old");
        assertThatThrownBy(() -> read(bytes(bad))).isInstanceOf(HistoryProblem.class);
    }
    @Test void rejectsUnknownMissingDuplicateTrailingAndMalformedUtf8() {
        String json = JSON.writeValueAsString(empty());
        for (byte[] raw : new byte[][] {
                new byte[0], new byte[] {(byte) 0xc3, 0x28},
                (json + " {}").getBytes(StandardCharsets.UTF_8),
                json.replace("\"format\":", "\"format\":\"duplicate\",\"format\":").getBytes(StandardCharsets.UTF_8),
                json.replace(LEGACY_FORMAT, "streaming-history-export/v99").getBytes(StandardCharsets.UTF_8) })
            assertThatThrownBy(() -> read(raw)).isInstanceOf(HistoryProblem.class);
        for (Consumer<ObjectNode> change : java.util.List.<Consumer<ObjectNode>>of(
                r -> r.put("secret", "no"), r -> r.remove("counts"),
                r -> r.put("schema_version", 99), r -> r.put("schema_version", "12"),
                r -> r.withObject("counts").put("movie", 1),
                r -> r.withObject("data").putArray("injected_table"))) {
            var root = empty(); change.accept(root);
            assertThatThrownBy(() -> read(bytes(root))).isInstanceOf(HistoryProblem.class);
        }
    }
    @Test void rejectsInvalidUuidRevisionUnknownColumnAndDuplicateIdentity() {
        for (Consumer<ObjectNode> change : java.util.List.<Consumer<ObjectNode>>of(
                r -> r.put("id", "1-1-1-1-1"), r -> r.put("version", -1),
                r -> r.put("version", 1.5), r -> r.put("user_year", 0),
                r -> r.put("created_at", "2026-12-23T12:00:00.123456789Z"),
                r -> r.put("user_title", " "), r -> r.put("unexpected", true))) {
            var root = empty(); change.accept(movie(root));
            assertThatThrownBy(() -> read(bytes(root))).isInstanceOf(HistoryProblem.class);
        }
        var root = empty(); var first = movie(root); movie(root).put("id", first.path("id").asText());
        assertThatThrownBy(() -> read(bytes(root))).isInstanceOf(HistoryProblem.class);
    }
    @Test void ratingZeroIsValidButInvalidRangeTypeOrMissingMovieIsRejected() {
        var root = empty(); String id = movie(root).path("id").asText();
        var rating = root.withObject("data").withArray("personal_rating").addObject();
        rating.put("movie_id", id); rating.put("score_tenths", 0); rating.put("version", 2); rating.put("updated_at", Instant.EPOCH.toString());
        root.withObject("counts").put("personal_rating", 1);
        assertThat(read(bytes(root))).isEqualTo(root);
        for (Consumer<ObjectNode> change : java.util.List.<Consumer<ObjectNode>>of(
                r -> r.put("score_tenths", 101), r -> r.put("score_tenths", "0"),
                r -> r.putNull("score_tenths"), r -> r.put("movie_id", UUID.randomUUID().toString()))) {
            var bad = root.deepCopy(); change.accept((ObjectNode) bad.path("data").path("personal_rating").get(0));
            assertThatThrownBy(() -> read(bytes(bad))).isInstanceOf(HistoryProblem.class);
        }
    }
}
