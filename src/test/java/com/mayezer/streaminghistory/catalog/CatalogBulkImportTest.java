package com.mayezer.streaminghistory.catalog;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class CatalogBulkImportTest {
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
