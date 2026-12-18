package com.mayezer.streaminghistory.config;

import java.io.IOException;
import java.net.URI;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

/** Restringe Host e Origin ao modo local, inclusive contra DNS rebinding. */
final class LocalRequestFilter extends OncePerRequestFilter {

    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        if (!LOCAL_HOSTS.contains(request.getServerName().toLowerCase(java.util.Locale.ROOT))
                || !hasSameOrigin(request)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private boolean hasSameOrigin(HttpServletRequest request) {
        String header = request.getHeader("Origin");
        if (header == null) {
            return true;
        }
        try {
            URI origin = URI.create(header);
            String scheme = origin.getScheme();
            int port = origin.getPort() == -1 ? ("https".equals(scheme) ? 443 : 80) : origin.getPort();
            return origin.getHost() != null
                    && origin.getUserInfo() == null
                    && (origin.getRawPath() == null || origin.getRawPath().isEmpty())
                    && origin.getRawQuery() == null && origin.getRawFragment() == null
                    && request.getScheme().equals(scheme)
                    && request.getServerName().equalsIgnoreCase(origin.getHost())
                    && request.getServerPort() == port;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }
}
