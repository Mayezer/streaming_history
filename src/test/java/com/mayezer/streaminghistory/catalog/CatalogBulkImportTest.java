package com.mayezer.streaminghistory.catalog;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class CatalogBulkImportTest {
    @Test void growingManifestResumesOnlyWhenEveryPreviousVerifiedMappingIsPreserved() {
        var old = new CatalogBulkImport.Report("a", java.util.Map.of("Q1", new CatalogBulkImport.Imported("IMPORTED", null, "READY", true)),
                true, null, java.util.Map.of("Q1", "movie/1"));
        CatalogBulkImport.validateResume(old, "b", java.util.Map.of("Q1", "movie/1", "Q2", "movie/2"));
        assertThatThrownBy(() -> CatalogBulkImport.validateResume(old, "b", java.util.Map.of("Q1", "movie/2")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CatalogBulkImport.validateResume(old, "b", java.util.Map.of("Q2", "movie/2")))
                .isInstanceOf(IllegalArgumentException.class);
        var legacy = new CatalogBulkImport.Report("a", old.results(), true, null, null);
        CatalogBulkImport.validateResume(legacy, "a", java.util.Map.of("Q1", "movie/1"));
        assertThatThrownBy(() -> CatalogBulkImport.validateResume(legacy, "b", java.util.Map.of("Q1", "movie/1")))
                .isInstanceOf(IllegalArgumentException.class);
    }
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static String manifest(String rows) {
        return "{\"format\":\"streaming-catalog-matches/v1\",\"country\":\"br\",\"modality\":\"subscription\",\"source\":\"MOVIE_OF_THE_NIGHT\",\"sourceComplete\":true,\"rows\":[" + rows + "]}";
    }
    private static final String ROW = "{\"sourceId\":\"1\",\"status\":\"MATCHED\",\"wikidataId\":\"Q900001\",\"tmdbId\":\"movie/123\"}";

    @Test void acceptsOnlyTheApprovedScopeAndSkipsExplicitUnresolvedRows() {
        var rows = CatalogBulkImport.matches(JSON.readTree(manifest(ROW + ",{\"sourceId\":\"2\",\"status\":\"NO_MATCH\",\"wikidataId\":null}")));
        assertThat(rows).containsExactly(new WikidataBulkClient.Match("Q900001", "movie/123"));
        assertThat(CatalogBulkImport.matches(JSON.readTree(manifest(ROW).replace("true", "false")))).hasSize(1);
        for (String invalid : java.util.List.of(manifest(ROW).replace("\"br\"", "\"us\""),
                manifest(ROW).replace("subscription", "rent"), manifest(ROW).replace("true", "\"invalid\""),
                manifest(ROW).replace("movie/123", "tv/123"))) {
            assertThatThrownBy(() -> CatalogBulkImport.matches(JSON.readTree(invalid))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void deduplicatesTheSameWorkButRejectsConflictingIdsAndDuplicateSourceRows() {
        assertThat(CatalogBulkImport.matches(JSON.readTree(manifest(ROW + "," + ROW.replace("\"1\"", "\"2\""))))).hasSize(1);
        assertThatThrownBy(() -> CatalogBulkImport.matches(JSON.readTree(manifest(ROW + "," + ROW))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CatalogBulkImport.matches(JSON.readTree(manifest(ROW + "," + ROW.replace("\"1\"", "\"2\"").replace("movie/123", "movie/456")))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
