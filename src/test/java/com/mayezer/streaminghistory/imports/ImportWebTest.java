package com.mayezer.streaminghistory.imports;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.history.HistoryData.Page;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.imports.ImportData.*;
import static com.mayezer.streaminghistory.imports.NetflixCsvParserTest.csv;
import static org.hamcrest.Matchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ImportController.class)
@Import({SecurityConfiguration.class, ImportWebTest.Configuration.class})
class ImportWebTest {
    static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000201");
    @Autowired MockMvc mvc;
    static MockMultipartHttpServletRequestBuilder upload(String text) {
        var request = multipart("/imports").file(new MockMultipartFile("file", csv(text)));
        request.param("source", "NETFLIX").param("format", NetflixCsvParser.FORMAT).param("scope", "pessoal");
        return request;
    }
    @Test void rendersFormReportCountersEscapedSourceAndPagination() throws Exception {
        mvc.perform(get("/imports")).andExpect(status().isOk())
                .andExpect(content().string(containsString("enctype=\"multipart/form-data\"")))
                .andExpect(content().string(containsString("action=\"/imports?_csrf=")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("confirmNewScope")));
        mvc.perform(get("/imports/" + ID)).andExpect(status().isOk())
                .andExpect(content().string(containsString("&lt;script&gt;")))
                .andExpect(content().string(not(containsString("<script>"))))
                .andExpect(content().string(containsString("02/01/2026")))
                .andExpect(content().string(containsString("conclusão desconhecida")))
                .andExpect(content().string(containsString("Próxima")));
        mvc.perform(get("/imports/" + ID).param("page", "1")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Anterior")));
    }
    @Test void uploadRequiresCsrfAndDoesNotBypassOriginCheck() throws Exception {
        mvc.perform(upload("Title,Date\nA,1/1/26")).andExpect(status().isForbidden());
        mvc.perform(upload("Title,Date\nA,1/1/26").with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(upload("Title,Date\nA,1/1/26").with(csrf()).header("Origin", "https://example.com"))
                .andExpect(status().isForbidden());
        mvc.perform(upload("Title,Date\nA,1/1/26").with(csrf())).andExpect(status().isSeeOther())
                .andExpect(redirectedUrl("/imports/" + ID));
    }
    @Test void uploadValidationAndMissingMultipartPartHaveClearStatuses() throws Exception {
        mvc.perform(upload("Title,Date\nA,1/1/26,extra").with(csrf())).andExpect(status().isUnprocessableContent());
        mvc.perform(upload("Title,Date\nA,1/1/26").param("source", "OTHER").with(csrf())).andExpect(status().isUnsupportedMediaType());
        mvc.perform(multipart("/imports").param("source", "NETFLIX").param("format", NetflixCsvParser.FORMAT)
                .param("scope", "pessoal").with(csrf())).andExpect(status().isBadRequest());
        mvc.perform(upload("x".repeat(NetflixCsvParser.MAX_BYTES + 1)).with(csrf())).andExpect(status().isContentTooLarge());
    }
    @Test void rejectsMalformedPagesIdsAndUnknownBatches() throws Exception {
        mvc.perform(get("/imports").param("page", "-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/imports").param("page", "invalid")).andExpect(status().isBadRequest());
        mvc.perform(get("/imports/invalid")).andExpect(status().isBadRequest());
        mvc.perform(get("/imports/" + UUID.randomUUID())).andExpect(status().isNotFound());
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class Configuration {
        @Bean ImportService imports() {
            return new ImportService(new NetflixCsvParser(), new ImportRepository(null) {
                final Batch batch = new Batch(ID, "pessoal", NetflixCsvParser.FORMAT, NetflixCsvParser.VERSION,
                        Instant.EPOCH, 26, 25, 1, "RECEIVED", null, 0, 0, 0, 0, 0);
                @Override public UUID save(String scope, boolean confirmed, String hash, List<Item> items) { return ID; }
                @Override public List<String> scopes() { return List.of("pessoal"); }
                @Override public Page<Batch> batches(int page) { return new Page<>(List.of(batch), page, 1); }
                @Override public Report report(UUID id, int page) {
                    if (!ID.equals(id)) throw new HistoryProblem(404, "Lote não encontrado.");
                    return new Report(batch, List.of(new Item(2, "<script>", "<script>", "1/2/26",
                            LocalDate.of(2026, 1, 2), State.WAITING, null)), page);
                }
            });
        }
    }
}
