package com.mayezer.streaminghistory;

import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

/** Reads the public form contract without depending on HTML rendering. */
final class HttpContract {
    private HttpContract() {}
    static String csrf(String body) {
        String token = JsonMapper.builder().build().readTree(body).path("csrf").path("token").asText();
        assertThat(token).isNotBlank();
        return token;
    }
}
