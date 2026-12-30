package com.mayezer.streaminghistory.portability;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.recommendations.RecommendationEligibility;
import com.mayezer.streaminghistory.recommendations.GenreProfile;

public final class PortableData {
    public static final String LEGACY_FORMAT = "streaming-history-export/v1";
    public static final String FORMAT = "streaming-history-export/v2";
    public record Scope(boolean partial, long retained, long excluded, long pending) {}
    public static final int MAX_BYTES = 50_000_000;
    static final int SCHEMA = 14;
    static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    record Table(String name, String columns, String key) {
        List<String> names() { return Arrays.stream(columns.split(" ")).map(s -> s.split(":")[0]).toList(); }
    }
    // Ordem de inserção respeita FKs; nomes/colunas SQL nunca vêm do upload.
    static final List<Table> TABLES = List.of(
        new Table("movie", "id:uuid user_title:?title user_year:?year created_at:instant updated_at:instant version:version", "id"),
        new Table("platform", "id:uuid slug:text display_name:label", "id"),
        new Table("catalog_metadata", "provider:provider external_id:qid document:film fetched_at:instant expires_at:instant schema_version:one", "provider external_id"),
        new Table("movie_external_identity", "movie_id:uuid provider:provider media_type:media external_id:qid", "movie_id provider"),
        new Table("viewing_command", "command_id:uuid viewing_event_id:uuid movie_id:uuid", "command_id"),
        new Table("viewing_event", "id:uuid command_id:?uuid movie_id:uuid observed_date:?date local_time:?time utc_offset_minutes:?offset zone_id:?zone occurred_at:?instant time_precision:precision platform_id:?uuid completion:completion origin:origin created_at:instant updated_at:instant version:version", "id"),
        new Table("personal_rating", "movie_id:uuid score_tenths:score updated_at:instant version:version", "movie_id"),
        new Table("recommendation_feedback", "movie_id:uuid kind:feedback updated_at:instant version:version", "movie_id"),
        new Table("import_scope", "source:source code:scope", "source code"),
        new Table("import_batch", "id:uuid source:source source_scope:scope format_version:importformat parser_version:text file_sha256:hash state:batchstate created_at:instant last_error:?text normalization_version:text", "id"),
        new Table("source_record", "id:uuid source:source source_scope:scope source_fingerprint:hash viewing_event_id:?uuid suppressed:boolean version:version created_at:instant", "id"),
        new Table("import_item", "id:uuid batch_id:uuid row_number:row original_title:text search_title:text original_date_text:text observed_date:?date time_precision:dateprecision completion:unknown state:itemstate reason:?text version:version source_record_id:?uuid", "id"),
        new Table("recommendation_interest", "id:uuid strategy:strategy provider:provider external_id:qid score:finite created_at:instant", "strategy external_id")
    );

    private PortableData() {}

    public static ObjectNode read(byte[] raw) {
        if (raw == null || raw.length == 0 || raw.length > MAX_BYTES)
            throw new HistoryProblem(422, "Selecione uma exportação JSON UTF-8 de até 50 MB.");
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
            var root = JSON.readTree(text);
            boolean filtered = FORMAT.equals(root.path("format").asString(""));
            require(filtered || LEGACY_FORMAT.equals(root.path("format").asString("")));
            var header = new ArrayList<>(List.of("format", "application_version", "schema_version", "exported_at", "counts", "data"));
            if (filtered) header.add("scope");
            if (root.path("schema_version").asInt() >= 14) header.add("preferences");
            fields(root, header);
            value(root.path("application_version"), "title");
            require(root.path("schema_version").isIntegralNumber() && root.path("schema_version").canConvertToInt() && Set.of(12, 13, SCHEMA).contains(root.path("schema_version").asInt()));
            value(root.path("exported_at"), "instant");
            if (root.path("schema_version").asInt() == SCHEMA) {
                require(filtered);
                var profile = JSON.treeToValue(root.path("preferences"), GenreProfile.class);
                require(JSON.valueToTree(profile).equals(root.path("preferences")));
            }
            var names = TABLES.stream().map(Table::name).toList();
            fields(root.path("data"), names); fields(root.path("counts"), names);
            for (var table : TABLES) {
                var rows = root.path("data").path(table.name());
                var count = root.path("counts").path(table.name());
                require(rows.isArray() && rows.size() <= 100_000 && count.isIntegralNumber() && count.canConvertToInt() && count.asInt() == rows.size());
                for (var row : rows) {
                    fields(row, table.names());
                    for (String column : table.columns().split(" ")) {
                        var parts = column.split(":");
                        if (parts[1].equals("film")) film(row.path(parts[0]), filtered);
                        else value(row.path(parts[0]), parts[1]);
                    }
                    semantics(table.name(), row);
                }
                unique(rows, table.key());
            }
            relations(root.path("data"));
            if (filtered) validateScope(root.path("scope"), root.path("data"));
            return (ObjectNode) root;
        } catch (Exception failure) {
            throw new HistoryProblem(422, "Exportação inválida ou incompatível. Confira versão, tipos, datas, contagens, duplicidades e referências.");
        }
    }

    public static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static void fields(JsonNode node, List<String> names) {
        require(node.isObject() && node.size() == names.size());
        for (String name : names) require(node.has(name));
    }

    private static void value(JsonNode node, String type) {
        if (type.startsWith("?")) { if (node.isNull()) return; type = type.substring(1); }
        switch (type) {
            case "version", "year", "offset", "score", "row", "one" -> {
                require(node.isIntegralNumber() && node.canConvertToLong()); long n = node.asLong();
                require(switch (type) {
                    case "year" -> n >= 1 && n <= 32767;
                    case "offset" -> n >= -1080 && n <= 1080;
                    case "score" -> n >= 0 && n <= 100;
                    case "row" -> n >= 2 && n <= 50001;
                    case "one" -> n == 1;
                    default -> n >= 0;
                });
            }
            case "boolean" -> require(node.isBoolean());
            case "finite" -> require(node.isNumber() && Double.isFinite(node.asDouble()));
            default -> {
                require(node.isString()); String s = node.asText(); require(s.indexOf('\0') < 0);
                switch (type) {
                    case "uuid" -> require(UUID.fromString(s).toString().equals(s));
                    case "instant" -> { var time = OffsetDateTime.parse(s); require(time.getYear() >= 1 && time.getYear() <= 9999 && time.getNano() % 1000 == 0); }
                    case "date" -> { int year = LocalDate.parse(s).getYear(); require(year >= 1 && year <= 9999); }
                    case "time" -> require(LocalTime.parse(s).getNano() % 1000 == 0);
                    case "zone" -> { require(s.length() <= 100); ZoneId.of(s); }
                    case "title" -> require(!s.isBlank());
                    case "label" -> require(!s.isBlank() && s.codePointCount(0, s.length()) <= 100);
                    case "qid" -> require(s.matches("Q[1-9][0-9]{0,14}"));
                    case "hash" -> require(s.matches("[0-9a-f]{64}"));
                    case "scope" -> require(s.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,99}"));
                    case "strategy" -> require(s.matches("content-v[123]|ridge-v[1-6]-[0-9a-f]{16}"));
                    case "provider" -> require(s.equals("WIKIDATA"));
                    case "media" -> require(s.equals("MOVIE"));
                    case "source" -> require(s.equals("NETFLIX"));
                    case "importformat" -> require(s.equals("netflix-viewing-history/v1"));
                    case "dateprecision" -> require(s.equals("DATE"));
                    case "unknown" -> require(s.equals("UNKNOWN"));
                    case "precision" -> require(Set.of("UNKNOWN", "DATE", "LOCAL_TIME", "INSTANT").contains(s));
                    case "completion" -> require(Set.of("COMPLETED", "INCOMPLETE", "UNKNOWN").contains(s));
                    case "origin" -> require(Set.of("MANUAL", "IMPORTED").contains(s));
                    case "feedback" -> require(s.equals("NOT_INTERESTED"));
                    case "batchstate" -> require(Set.of("RECEIVED", "PROCESSING", "AWAITING_REVIEW", "COMPLETED", "COMPLETED_WITH_ISSUES", "FAILED", "INTERRUPTED").contains(s));
                    case "itemstate" -> require(Set.of("WAITING", "PENDING_MATCH", "PENDING_DUPLICATE", "CONFLICT", "ADDED", "LINKED_EXISTING", "DUPLICATE", "REJECTED", "IGNORED").contains(s));
                    case "text" -> { }
                    default -> throw new IllegalArgumentException();
                }
            }
        }
    }

    private static void film(JsonNode node, boolean filtered) {
        var names = new ArrayList<>(List.of("id", "title", "sourceTitle", "year", "runtimeMinutes", "description", "genres", "directors", "revision"));
        if (filtered) {
            names.add("productionCountries");
            var origin = node.path("productionCountries");
            fields(origin, List.of("ids", "complete"));
            require(origin.path("ids").isArray() && origin.path("complete").isBoolean());
            var ids = new HashSet<String>();
            for (var id : origin.path("ids")) {
                value(id, "qid");
                require(ids.add(id.asText()));
            }
        }
        fields(node, names);
        value(node.path("id"), "qid"); value(node.path("title"), "title");
        require(node.path("title").asText().codePointCount(0, node.path("title").asText().length()) <= 1000);
        value(node.path("sourceTitle"), "?text"); value(node.path("description"), "?text");
        value(node.path("year"), "?year"); value(node.path("runtimeMinutes"), "?version");
        value(node.path("revision"), "version");
        for (String name : List.of("genres", "directors")) {
            require(node.path(name).isArray());
            for (var item : node.path(name)) {
                fields(item, List.of("id", "label")); value(item.path("id"), "qid"); value(item.path("label"), "title");
            }
        }
        var film = JSON.treeToValue(node, Film.class);
        if (filtered) require(RecommendationEligibility.country(film.productionCountries()) == RecommendationEligibility.ELIGIBLE);
    }

    private static void validateScope(JsonNode scope, JsonNode data) {
        fields(scope, List.of("partial", "retained", "excluded", "pending"));
        require(scope.path("partial").isBoolean() && scope.path("partial").asBoolean());
        for (String field : List.of("retained", "excluded", "pending")) value(scope.path(field), "version");
        require(scope.path("retained").asLong() == data.path("catalog_metadata").size());
        reference(data, "movie", "id", "movie_external_identity", "movie_id");
        reference(data, "movie_external_identity", "external_id", "catalog_metadata", "external_id");
        var linked = new HashSet<>(index(data.path("movie_external_identity"), "external_id").keySet());
        linked.addAll(index(data.path("recommendation_interest"), "external_id").keySet());
        require(linked.size() == data.path("catalog_metadata").size());
        reference(data, "platform", "id", "viewing_event", "platform_id");
        reference(data, "import_scope", "code", "source_record", "source_scope");
        reference(data, "import_batch", "id", "import_item", "batch_id");
        for (var row : data.path("import_batch"))
            require(row.path("state").asText().equals("COMPLETED") && row.path("last_error").isNull()
                    && row.path("parser_version").asText().equals("filtered-v2")
                    && row.path("normalization_version").asText().equals("netflix-original/1")
                    && row.path("file_sha256").asText().equals(sha256(("filtered-v2:" + row.path("id").asText()).getBytes(StandardCharsets.UTF_8))));
        for (var row : data.path("import_item"))
            require(!row.path("source_record_id").isNull() && row.path("reason").isNull()
                    && row.path("original_title").equals(row.path("search_title"))
                    && row.path("original_date_text").equals(row.path("observed_date")));
        for (var row : data.path("source_record")) require(!row.path("suppressed").asBoolean());
    }

    private static void semantics(String table, JsonNode row) {
        switch (table) {
            case "catalog_metadata" -> {
                require(row.path("external_id").equals(row.path("document").path("id")));
                require(instant(row.path("expires_at")).isAfter(instant(row.path("fetched_at"))));
            }
            case "viewing_event" -> {
                String precision = row.path("time_precision").asText();
                boolean date = !row.path("observed_date").isNull(), time = !row.path("local_time").isNull();
                boolean offset = !row.path("utc_offset_minutes").isNull(), occurred = !row.path("occurred_at").isNull();
                switch (precision) {
                    case "UNKNOWN" -> require(!date && !time && !offset && !occurred && row.path("zone_id").isNull());
                    case "DATE" -> require(date && !time && !offset && !occurred && row.path("zone_id").isNull());
                    case "LOCAL_TIME" -> require(date && time && !offset && !occurred);
                    case "INSTANT" -> {
                        require(date && time && offset && occurred);
                        var local = LocalDate.parse(row.path("observed_date").asText()).atTime(LocalTime.parse(row.path("local_time").asText()));
                        var zoneOffset = ZoneOffset.ofTotalSeconds(row.path("utc_offset_minutes").asInt() * 60);
                        require(local.toInstant(zoneOffset).equals(instant(row.path("occurred_at"))));
                        if (!row.path("zone_id").isNull()) require(ZoneId.of(row.path("zone_id").asText()).getRules().getValidOffsets(local).contains(zoneOffset));
                    }
                    default -> throw new IllegalArgumentException();
                }
            }
            case "source_record" -> require(row.path("suppressed").asBoolean() == row.path("viewing_event_id").isNull());
            case "import_item" -> {
                String state = row.path("state").asText();
                boolean done = Set.of("ADDED", "LINKED_EXISTING", "DUPLICATE").contains(state);
                require(done == !row.path("source_record_id").isNull());
                if (Set.of("REJECTED", "IGNORED").contains(state)) require(!row.path("reason").isNull() && !row.path("reason").asText().isEmpty());
                else {
                    require(!row.path("observed_date").isNull());
                    int year = LocalDate.parse(row.path("observed_date").asText()).getYear();
                    int length = row.path("search_title").asText().codePointCount(0, row.path("search_title").asText().length());
                    require(year >= 2000 && year <= 2099 && length >= 1 && length <= 500);
                }
            }
            default -> { }
        }
    }

    private static void relations(JsonNode data) {
        unique(data.path("platform"), "slug"); unique(data.path("viewing_command"), "viewing_event_id");
        unique(data.path("viewing_event"), "command_id");
        unique(data.path("movie_external_identity"), "provider media_type external_id");
        unique(data.path("import_batch"), "source source_scope file_sha256");
        unique(data.path("import_item"), "batch_id row_number"); unique(data.path("recommendation_interest"), "id");
        for (String table : List.of("movie_external_identity", "viewing_command", "viewing_event", "personal_rating", "recommendation_feedback"))
            reference(data, table, "movie_id", "movie", "id");
        reference(data, "viewing_event", "command_id", "viewing_command", "command_id");
        reference(data, "viewing_event", "platform_id", "platform", "id");
        reference(data, "import_batch", "source source_scope", "import_scope", "source code");
        reference(data, "source_record", "source source_scope", "import_scope", "source code");
        reference(data, "source_record", "viewing_event_id", "viewing_event", "id");
        reference(data, "import_item", "batch_id", "import_batch", "id");
        reference(data, "import_item", "source_record_id", "source_record", "id");
        reference(data, "recommendation_interest", "provider external_id", "catalog_metadata", "provider external_id");
        var commands = index(data.path("viewing_command"), "command_id");
        for (var event : data.path("viewing_event")) if (!event.path("command_id").isNull()) {
            var command = commands.get(key(event, "command_id"));
            require(command.path("viewing_event_id").equals(event.path("id")));
        }
        var batches = index(data.path("import_batch"), "id");
        var receipts = index(data.path("source_record"), "id");
        for (var item : data.path("import_item")) if (!item.path("source_record_id").isNull()) {
            var batch = batches.get(key(item, "batch_id")); var receipt = receipts.get(key(item, "source_record_id"));
            require(batch.path("source").equals(receipt.path("source")) && batch.path("source_scope").equals(receipt.path("source_scope")));
        }
    }

    private static List<JsonNode> key(JsonNode row, String columns) {
        return Arrays.stream(columns.split(" ")).map(row::path).toList();
    }
    private static Map<List<JsonNode>, JsonNode> index(JsonNode rows, String columns) {
        var result = new HashMap<List<JsonNode>, JsonNode>();
        for (var row : rows) result.put(key(row, columns), row);
        return result;
    }
    private static void unique(JsonNode rows, String columns) {
        var seen = new HashSet<List<JsonNode>>();
        for (var row : rows) { var key = key(row, columns); if (key.stream().noneMatch(JsonNode::isNull)) require(seen.add(key)); }
    }
    private static void reference(JsonNode data, String from, String columns, String to, String target) {
        var keys = index(data.path(to), target).keySet();
        for (var row : data.path(from)) { var key = key(row, columns); if (key.stream().noneMatch(JsonNode::isNull)) require(keys.contains(key)); }
    }
    private static Instant instant(JsonNode node) { return OffsetDateTime.parse(node.asText()).toInstant(); }
    private static void require(boolean condition) { if (!condition) throw new IllegalArgumentException(); }
}
