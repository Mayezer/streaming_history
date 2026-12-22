package com.mayezer.streaminghistory.config;

import jakarta.servlet.ServletException;
import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class LocalRequestFilterTest {

    private final LocalRequestFilter filter = new LocalRequestFilter();

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "127.0.0.1", "LOCALHOST"})
    void acceptsLocalHostWithoutOrigin(String host) throws Exception {
        MockHttpServletRequest request = request(host, null);
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isSameAs(request);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"example.com", "localhost.example.com", "127.0.0.1.example.com", "192.168.0.1", "0.0.0.0"})
    void rejectsForeignHostsEvenWithLocalForwardedHeader(String host) throws Exception {
        MockHttpServletRequest request = request(host, null);
        request.addHeader("X-Forwarded-Host", "localhost");

        assertRejected(request);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:8080", "http://LOCALHOST:8080"})
    void acceptsOnlyTheSameOrigin(String origin) throws Exception {
        MockHttpServletRequest request = request("localhost", origin);
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isSameAs(request);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://example.com:8080", "http://localhost:9090", "https://localhost:8080",
            "http://127.0.0.1:8080", "null", "", "not an origin", "http://localhost:8080/",
            "http://user@localhost:8080", "http://localhost:8080?query=1", "http://localhost:8080#fragment",
            "http://localhost:8080 http://example.com"
    })
    void rejectsCrossOriginOpaqueAndMalformedOrigins(String origin) throws Exception {
        assertRejected(request("localhost", origin));
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
    void defersLocalOpaqueMutationsToTheCsrfFilter(String method) throws Exception {
        var request = request("127.0.0.1", "null");
        request.setMethod(method);
        var chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isSameAs(request);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD", "OPTIONS", "TRACE"})
    void rejectsOpaqueRequestsThatWouldNotRequireCsrf(String method) throws Exception {
        var request = request("127.0.0.1", "null");
        request.setMethod(method);
        assertRejected(request);
    }

    @Test
    void opaqueMutationDoesNotAcceptForeignHostsOrTrustForwardedHost() throws Exception {
        var request = request("example.com", "null");
        request.setMethod("POST");
        request.addHeader("X-Forwarded-Host", "127.0.0.1");
        assertRejected(request);
    }

    @Test
    void acceptsImplicitDefaultHttpPort() throws Exception {
        MockHttpServletRequest request = request("localhost", "http://localhost");
        request.setServerPort(80);
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isSameAs(request);
    }

    private MockHttpServletRequest request(String host, String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        request.setServerName(host);
        request.setServerPort(8080);
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        return request;
    }

    private void assertRejected(MockHttpServletRequest request) throws ServletException, IOException {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chain.getRequest()).isNull();
    }
}
