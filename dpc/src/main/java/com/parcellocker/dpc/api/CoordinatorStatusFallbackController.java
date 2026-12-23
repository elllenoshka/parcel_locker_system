
package com.parcellocker.dpc.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(
        name = "app.coordinator-enabled",
        havingValue = "false",
        matchIfMissing = true
)
public class CoordinatorStatusFallbackController {

    private final String instance;

    public CoordinatorStatusFallbackController(
            @Value("${app.coordinator-id:coordinator-a}")
            String instance) {
        this.instance = instance;
    }

    public record CoordinatorState(
            String owner,
            long generation,
            String instance,
            boolean is_owner,
            int ttl_seconds
    ) {}

    @GetMapping("/v1/coordinator")
    public CoordinatorState status() {
        return new CoordinatorState(
                null,
                0,
                instance,
                false,
                5
        );
    }
}
