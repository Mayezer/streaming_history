package com.mayezer.streaminghistory.home;

import com.mayezer.streaminghistory.config.SecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(HomeController.class)
@Import({SecurityConfiguration.class, HomeSecurityTest.ProbeConfiguration.class})
class HomeSecurityTest {

    @Autowired MockMvc mvc;

    @Test
    void rendersPortuguesePageWithSecurityHeadersWithoutLogin() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("lang=\"pt-BR\"")))
                .andExpect(content().string(containsString("Seu histórico e suas próximas escolhas")))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Content-Security-Policy", containsString("form-action 'self'")))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
        mvc.perform(get("/css/app.css")).andExpect(status().isOk());
        mvc.perform(get("/login")).andExpect(status().isNotFound());
    }

    @Test
    void rejectsMutationWithoutCsrf() throws Exception {
        mvc.perform(post("/_test/mutation")).andExpect(status().isForbidden());
    }

    @Test
    void acceptsMutationWithValidCsrf() throws Exception {
        mvc.perform(post("/_test/mutation").with(csrf()))
                .andExpect(status().isOk()).andExpect(content().string("ok"));
    }

    @Test
    void rejectsMutationWithInvalidCsrf() throws Exception {
        mvc.perform(post("/_test/mutation").with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void validCsrfDoesNotAllowAForeignOrigin() throws Exception {
        mvc.perform(post("/_test/mutation").with(csrf()).header("Origin", "https://example.com"))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectsForeignHost() throws Exception {
        mvc.perform(get("/").with(request -> { request.setServerName("example.com"); return request; }))
                .andExpect(status().isForbidden());
    }

    // Este endpoint é registrado somente no contexto de teste.
    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {
        @Bean ProbeController probeController() { return new ProbeController(); }
    }

    @RestController
    static class ProbeController {
        @PostMapping("/_test/mutation")
        String mutation() { return "ok"; }
    }
}
