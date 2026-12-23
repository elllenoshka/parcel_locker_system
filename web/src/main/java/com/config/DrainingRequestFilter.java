package com.config;

import com.lifecycle.ApplicationReadiness;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DrainingRequestFilter extends OncePerRequestFilter {

    private static final String ALLOWED_ORIGIN = "http://localhost:63342";

    private final ApplicationReadiness readiness;

    public DrainingRequestFilter(ApplicationReadiness readiness) {
        this.readiness = readiness;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String path = request.getRequestURI().substring(
                request.getContextPath().length());

        if ("/health".equals(path) || "/ready".equals(path)) {
            filterChain.doFilter(request, response);
            return;
        }

        if (!readiness.isReady()) {
            if (ALLOWED_ORIGIN.equals(request.getHeader("Origin"))) {
                response.setHeader("Access-Control-Allow-Origin", ALLOWED_ORIGIN);
                response.setHeader("Access-Control-Allow-Credentials", "true");
                response.setHeader("Access-Control-Expose-Headers", "Retry-After, X-Request-ID");
                response.addHeader("Vary", "Origin");
            }
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setHeader("Retry-After", "5");
            response.setContentType("application/problem+json");
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write("""
                    {
                      "type": "about:blank",
                      "title": "Service Unavailable",
                      "status": 503,
                      "detail": "This instance is not accepting new work."
                    }
                    """);
            return;
        }

        filterChain.doFilter(request, response);
    }
}
