package com.parcellocker.dpc.api;

import com.parcellocker.dpc.service.RayEffectService;
import com.parcellocker.dpc.service.RayEffectService.EffectDecision;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/v1/internal/ray")
@ConditionalOnProperty(
        name = "app.execution-mode",
        havingValue = "ray")
public class RayEffectController {

    private static final Logger log =
            LoggerFactory.getLogger(RayEffectController.class);

    private final RayEffectService effects;
    private final String internalToken;

    public RayEffectController(
            RayEffectService effects,
            @Value("${app.ray.internal-token}") String internalToken) {

        this.effects = effects;
        this.internalToken = internalToken;
    }

    @PostMapping("/effects")
    public EffectDecision accept(
            @RequestHeader(
                    value = "X-Ray-Internal-Token",
                    required = false) String token,
            @RequestBody DropOffRequest request) {

        if (!internalToken.equals(token)) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "Forbidden",
                    "Invalid internal Ray token");
        }

        EffectDecision result = effects.accept(request);

        log.info(
                "RAY_EFFECT_ACCEPTED drop_id={} decision={} replayed={}",
                result.dropId(),
                result.decision(),
                result.replayed()
        );

        return result;
    }
}
