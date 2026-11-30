package com.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class HealthController {
    @Value("${INSTANCE:unknown}")
    private String instance;

    @GetMapping("/health")
    public Map<String,String> health() {
        return Map.of("status", "UP",
                "instance", instance);
    }
}
