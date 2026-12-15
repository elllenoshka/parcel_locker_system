package com.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

@Component
public class CsrfProtectionFilter extends OncePerRequestFilter {

    private static final String ALLOWED_ORIGIN =
            "http://localhost:63342";

    private static final Set<String> STATE_CHANGING_METHODS =
            Set.of("POST", "PUT", "PATCH", "DELETE");

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String method = request.getMethod();

        if (!STATE_CHANGING_METHODS.contains(method)) {
            filterChain.doFilter(request, response);
            return;
        }

        String origin = request.getHeader("Origin");
        String fetchSite = request.getHeader("Sec-Fetch-Site");

        if (!ALLOWED_ORIGIN.equals(origin)
                || "cross-site".equalsIgnoreCase(fetchSite)) {

            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/problem+json");
            response.setCharacterEncoding("UTF-8");

            response.getWriter().write("""
                    {
                        "type": "about:blank",
                        "title": "Forbidden",
                        "status": 403,
                        "detail": "Request rejected by CSRF protection.",
                        "instance": "%s"
                    }
                    """.formatted(request.getRequestURI()));

            return;
        }

        filterChain.doFilter(request, response);
    }
}