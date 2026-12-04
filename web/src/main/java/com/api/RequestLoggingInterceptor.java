package com.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Component
public class RequestLoggingInterceptor implements HandlerInterceptor {

    private static final String START_TIME = "reqStartTime";
    private static final String REQUEST_ID = "requestId";

    private final ObjectMapper objectMapper;

    public RequestLoggingInterceptor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Value("${INSTANCE:unknown}")
    private String instance;

    @Override
    public boolean preHandle(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler
    ) {
        request.setAttribute(START_TIME, System.currentTimeMillis());

        String requestId = UUID.randomUUID().toString();

        request.setAttribute(REQUEST_ID, requestId);
        response.setHeader("X-Request-ID", requestId);

        return true;
    }

    @Override
    public void afterCompletion(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler,
            Exception ex
    ) {
        String timestamp = Instant.now().toString();
        long startTime = (long) request.getAttribute(START_TIME);
        long duration = System.currentTimeMillis() - startTime;

        String route = request.getRequestURI();
        int statusCode = response.getStatus();

        try {
            Map<String, Object> log = new LinkedHashMap<>();
            log.put("timestamp", timestamp);
            log.put("route", route);
            log.put("status", statusCode);
            log.put("instance", instance);
            log.put("duration_ms", duration);
            log.put("request_id", request.getAttribute(REQUEST_ID));

            System.out.println(objectMapper.writeValueAsString(log));

        } catch (JsonProcessingException e) {
            System.err.println(
                    "Failed to serialize request log: " + e.getMessage()
            );
        }
    }
}