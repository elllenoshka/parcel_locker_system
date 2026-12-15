
package com.api;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class CorsConfig implements WebMvcConfigurer {

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/v1/**")
                .allowedOrigins("http://localhost:63342")
                .allowedMethods(
                        "GET",
                        "POST",
                        "PUT",
                        "PATCH",
                        "DELETE",
                        "OPTIONS"
                )
                .allowedHeaders(
                        "Content-Type",
                        "If-Match",
                        "Idempotency-Key",
                        "X-Request-ID",
                        "X-Test-Fail-After-Commit"
                )
                .exposedHeaders(
                        "ETag",
                        "Location",
                        "Retry-After",
                        "X-Request-ID"
                )
                .allowCredentials(true);
    }
}
