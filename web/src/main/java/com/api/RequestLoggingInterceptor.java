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

@Component
public class RequestLoggingInterceptor implements HandlerInterceptor {
    private static final String START_TIME = "reqStartTime";
    private final ObjectMapper objectMapper;

    public RequestLoggingInterceptor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Value("${INSTANCE:unknown}")
    private String instance;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        request.setAttribute(START_TIME, System.currentTimeMillis());
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) throws Exception {
        String timestamp = Instant.now().toString();
        long startTime = (long) request.getAttribute(START_TIME);
        long duration = System.currentTimeMillis()-startTime;
        String route = request.getRequestURI();
        int statusCode = response.getStatus();

        try {
            Map<String, Object> log = new LinkedHashMap<>();
            log.put("timestamp", timestamp);
            log.put("route", route);
            log.put("status", statusCode);
            log.put("instance", instance);
            log.put("duration_ms", duration);
            System.out.println(objectMapper.writeValueAsString(log));
        }catch (JsonProcessingException e){
            System.err.println("Failed to serialize request log: " + e.getMessage());
        }
    }
}
