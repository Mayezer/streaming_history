package com.mayezer.streaminghistory.portability;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.config.SecurityConfiguration;
import static com.mayezer.streaminghistory.portability.PortableDataTest.*;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(DataController.class)
@Import(SecurityConfiguration.class)
class DataWebTest {
    @Autowired MockMvc mvc;
    @MockitoBean DataService service;
    MockMultipartFile file(byte[] raw) { return new MockMultipartFile("file", "private.json", "application/json", raw); }

    @Test void pageOffersExportAndProtectedValidationAndExportUsesNoStoreAttachment() throws Exception {
        byte[] raw = bytes(empty()); when(service.export()).thenReturn(raw);
        mvc.perform(get("/data")).andExpect(status().isOk()).andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("sem filmes")));
        mvc.perform(get("/data/export")).andExpect(status().isOk()).andExpect(content().bytes(raw))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Disposition", containsString("attachment;")));
    }
    @Test void previewDoesNotWriteAndConfirmationRestoresExactlyTheValidatedBytesOnce() throws Exception {
        var session = new MockHttpSession(); byte[] raw = bytes(empty()); String hash = PortableData.sha256(raw);
        mvc.perform(multipart("/data/restore/validate").file(file(raw)).session(session).with(csrf()))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Nenhum registro foi gravado")))
                .andExpect(content().string(containsString(hash))).andExpect(content().string(containsString("catalog_metadata")));
        verifyNoInteractions(service);
        mvc.perform(post("/data/restore/confirm").session(session).with(csrf()).param("hash", hash))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(post("/data/restore/confirm").session(session).with(csrf()).param("hash", hash).param("confirmed", "true"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Restauração concluída")));
        verify(service).restore(raw);
        mvc.perform(post("/data/restore/confirm").session(session).with(csrf()).param("hash", hash).param("confirmed", "true"))
                .andExpect(status().isConflict());
        verifyNoMoreInteractions(service);
    }
    @Test void csrfOriginInvalidUploadAndMissingPreviewPreventRestoration() throws Exception {
        byte[] raw = bytes(empty());
        mvc.perform(multipart("/data/restore/validate").file(file(raw))).andExpect(status().isForbidden());
        mvc.perform(multipart("/data/restore/validate").file(file(raw)).with(csrf()).header("Origin", "https://example.com"))
                .andExpect(status().isForbidden());
        mvc.perform(multipart("/data/restore/validate").file(file("{}".getBytes())).with(csrf())).andExpect(status().isUnprocessableEntity());
        mvc.perform(post("/data/restore/confirm").param("hash", PortableData.sha256(raw)).param("confirmed", "true"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/data/restore/confirm").with(csrf()).param("hash", PortableData.sha256(raw)).param("confirmed", "true"))
                .andExpect(status().isConflict());
        verifyNoInteractions(service);
    }
    @Test void changedHashExpiredPreviewOrDifferentSessionCannotRestore() throws Exception {
        byte[] raw = bytes(empty()); String hash = PortableData.sha256(raw);
        for (boolean expired : new boolean[] {true, false}) {
            var session = new MockHttpSession();
            session.setAttribute(DataPreviews.KEY, new DataPreviews.Preview(raw, hash, expired ? Instant.EPOCH : Instant.now().plusSeconds(600), java.util.UUID.randomUUID()));
            mvc.perform(post("/data/restore/confirm").session(session).with(csrf()).param("hash", expired ? hash : "0".repeat(64)).param("confirmed", "true"))
                    .andExpect(status().isConflict());
        }
        verifyNoInteractions(service);
    }
}
