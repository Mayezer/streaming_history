package com.mayezer.streaminghistory.frontend;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.portability.*;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({FrontendDataController.class, LegacyRouteController.class})
@Import(SecurityConfiguration.class)
class FrontendDataWebTest {
    static final String BASE = "/api/frontend/data", TYPE = "application/x-www-form-urlencoded";
    @Autowired MockMvc mvc;
    @MockitoBean DataService data;
    final JsonMapper json = new JsonMapper();
    byte[] empty() {
        var root = json.createObjectNode().put("format", PortableData.LEGACY_FORMAT).put("application_version", "fixture")
                .put("schema_version", 12).put("exported_at", "2026-12-20T12:30:15Z");
        var counts = root.putObject("counts"); var rows = root.putObject("data");
        for (String name : List.of("movie", "platform", "catalog_metadata", "movie_external_identity", "viewing_command", "viewing_event", "personal_rating", "recommendation_feedback", "import_scope", "import_batch", "source_record", "import_item", "recommendation_interest")) {counts.put(name, 0); rows.putArray(name);}
        return json.writeValueAsBytes(root);
    }
    MockMultipartFile file(byte[] raw) { return new MockMultipartFile("file", "../../private.json", "application/json", raw); }
    String validate(MockHttpSession session, byte[] raw) throws Exception {
        var result = mvc.perform(multipart(BASE + "/restore/validate").file(file(raw)).session(session).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.preview.collections.length()").value(13))
                .andExpect(jsonPath("$.preview.bytes").doesNotExist()).andExpect(jsonPath("$.preview.hash").doesNotExist()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("preview").path("token").asText();
    }
    @Test void readAndDownloadArePrivateAndNeverRestoreOrExposePreviewBytes() throws Exception {
        when(data.export()).thenReturn(empty());
        mvc.perform(get(BASE)).andExpect(status().isOk()).andExpect(jsonPath("$.preview").isEmpty())
                .andExpect(jsonPath("$.csrf.token").isString()).andExpect(header().string("Cache-Control", containsString("no-store")));
        mvc.perform(get(BASE + "/export")).andExpect(status().isOk()).andExpect(content().bytes(empty()))
                .andExpect(header().string("Content-Disposition", containsString("attachment;")));
        verify(data, never()).restore(any());
    }
    @Test void previewRequiresCsrfAndSameOriginAndNeverWrites() throws Exception {
        mvc.perform(multipart(BASE + "/restore/validate").file(file(empty()))).andExpect(status().isForbidden());
        mvc.perform(multipart(BASE + "/restore/validate").file(file(empty())).with(csrf()).header("Origin", "https://example.com")).andExpect(status().isForbidden());
        validate(new MockHttpSession(), empty()); verifyNoInteractions(data);
    }
    @Test void currentPreviewRequiresExplicitConfirmationRestoresExactBytesAndIsSingleUse() throws Exception {
        var session = new MockHttpSession(); byte[] raw = empty(); String token = validate(session, raw);
        mvc.perform(post(BASE + "/restore/confirm").contentType(TYPE).session(session).with(csrf()).param("previewToken", token))
                .andExpect(status().isUnprocessableContent());
        verifyNoInteractions(data);
        mvc.perform(post(BASE + "/restore/confirm").contentType(TYPE).session(session).with(csrf()).param("previewToken", token).param("confirmed", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.saved").value(true));
        verify(data).restore(raw);
        mvc.perform(post(BASE + "/restore/confirm").contentType(TYPE).session(session).with(csrf()).param("previewToken", token).param("confirmed", "true"))
                .andExpect(status().isConflict()); verifyNoMoreInteractions(data);
    }
    @Test void repeatedSameFileRotatesTokenAndOldFormCannotConfirmNewPreview() throws Exception {
        var session = new MockHttpSession(); String before = validate(session, empty()), after = validate(session, empty());
        assertThat(after).isNotEqualTo(before);
        mvc.perform(post(BASE + "/restore/confirm").contentType(TYPE).session(session).with(csrf()).param("previewToken", before).param("confirmed", "true"))
                .andExpect(status().isConflict()); verifyNoInteractions(data);
    }
    @Test void invalidReplacementAndDifferentSessionCannotRestorePreviousPreview() throws Exception {
        var session = new MockHttpSession(); String token = validate(session, empty());
        mvc.perform(post(BASE + "/restore/confirm").contentType(TYPE).with(csrf()).param("previewToken", token).param("confirmed", "true"))
                .andExpect(status().isConflict());
        mvc.perform(multipart(BASE + "/restore/validate").file(file("{}".getBytes())).session(session).with(csrf())).andExpect(status().isUnprocessableContent());
        mvc.perform(post(BASE + "/restore/confirm").contentType(TYPE).session(session).with(csrf()).param("previewToken", token).param("confirmed", "true"))
                .andExpect(status().isConflict()); verifyNoInteractions(data);
    }
    @Test void retiredFormsCannotConsumeOrReplaceTheCurrentPreview() throws Exception {
        var session = new MockHttpSession(); String token = validate(session, empty());
        mvc.perform(post("/data/restore/confirm").session(session).with(csrf()).param("confirmed", "true"))
                .andExpect(status().isGone());
        mvc.perform(multipart("/data/restore/validate").file(file(empty())).session(session).with(csrf()))
                .andExpect(status().isGone());
        verifyNoInteractions(data);
        mvc.perform(post(BASE + "/restore/confirm").contentType(TYPE).session(session).with(csrf()).param("previewToken", token).param("confirmed", "true"))
                .andExpect(status().isOk());
        verify(data).restore(empty());
        mvc.perform(get(BASE).session(session)).andExpect(jsonPath("$.preview").isEmpty());
    }
    @Test void occupiedDestinationAndUnexpectedFailuresPreserveSafeErrors() throws Exception {
        var session = new MockHttpSession(); String token = validate(session, empty());
        doThrow(new HistoryProblem(409, "O destino não está vazio.")).when(data).restore(any());
        mvc.perform(post(BASE + "/restore/confirm").contentType(TYPE).session(session).with(csrf()).param("previewToken", token).param("confirmed", "true"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("O destino não está vazio."));
        when(data.export()).thenThrow(new IllegalStateException("secret /private/path"));
        mvc.perform(get(BASE + "/export")).andExpect(status().isInternalServerError()).andExpect(content().string(not(containsString("secret"))));
    }
    @Test void servletMultipartRejectionIsLocalizedJsonAndInvalidatesPriorPreview() throws Exception {
        var session = new MockHttpSession(); validate(session, empty());
        var broken = new MockMultipartFile("file", empty()) {
            @Override public java.io.InputStream getInputStream() {throw new org.springframework.web.multipart.MaxUploadSizeExceededException(50_000_000);}
        };
        mvc.perform(multipart(BASE + "/restore/validate").file(broken).session(session).with(csrf()))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.message").value(containsString("50 MB")));
        mvc.perform(get(BASE).session(session)).andExpect(jsonPath("$.preview").isEmpty());
        verify(data).scope(); verifyNoMoreInteractions(data);
    }

}
