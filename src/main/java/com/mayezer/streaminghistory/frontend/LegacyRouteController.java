package com.mayezer.streaminghistory.frontend;

import java.net.URI;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Keeps saved page addresses usable after retiring the server-rendered interface. */
@RestController
public class LegacyRouteController {
    @GetMapping({"/", "/history", "/statistics", "/movies/search", "/movies/new", "/movies/{id}",
            "/viewings/new", "/viewings/{id}/edit", "/viewings/{id}/delete", "/catalog/search", "/catalog/{id}",
            "/imports", "/imports/{batch}", "/imports/{batch}/items/{id}", "/recommendations",
            "/recommendations/rewatch", "/recommendations/comparison", "/recommendations/model",
            "/recommendations/training", "/recommendations/feedback", "/recommendations/learning",
            "/recommendations/{id}/availability", "/recommendations/{id}/rating", "/data", "/data/export"})
    ResponseEntity<Void> page(HttpServletRequest request) {
        String path = request.getRequestURI();
        String destination = switch (path) {
            case "/" -> "/app/";
            case "/recommendations/learning" -> "/app/recommendations/model";
            case "/data/export" -> "/api/frontend/data/export";
            default -> "/app" + path;
        };
        String query = request.getQueryString();
        if (query != null && !query.isEmpty()) destination += "?" + query;
        return ResponseEntity.status(302).location(URI.create(destination)).build();
    }

    // Old forms must never replay a write or silently discard it through a page redirect.
    @PostMapping({"/movies", "/movies/{*path}", "/viewings", "/viewings/{*path}", "/catalog/{*path}",
            "/imports", "/imports/{*path}", "/recommendations/{*path}", "/data/{*path}"})
    ResponseEntity<Map<String, String>> retiredForm() {
        return ResponseEntity.status(410).body(Map.of("message",
                "Este formulário foi desativado. Abra a interface atual e confira os dados antes de enviar novamente.",
                "url", "/app/"));
    }
}
