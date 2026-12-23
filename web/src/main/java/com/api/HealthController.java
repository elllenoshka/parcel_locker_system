package com.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import com.lifecycle.ApplicationReadiness;

import java.util.Map;

@RestController
public class HealthController {

    private final ApplicationReadiness readiness;

    public HealthController(ApplicationReadiness readiness) {
        this.readiness = readiness;
    }

    @GetMapping("/ready")
    public ResponseEntity<Map<String, String>> ready() {
        if (!readiness.isReady()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("status", readiness.getState().name()));
        }
        return ResponseEntity.ok(Map.of("status", "ACCEPTING"));
    }

    @GetMapping("/health")
    public Map<String,String> health() {
        return Map.of("status", "UP");
    }
}
