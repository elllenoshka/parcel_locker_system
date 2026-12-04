package com.parcellocker.dpc.api;

import com.parcellocker.dpc.compute.AccumulationMode;
import com.parcellocker.dpc.compute.IntegrationFunction;
import com.parcellocker.dpc.compute.IntegrationMethod;
import com.parcellocker.dpc.compute.IntegrationResult;
import com.parcellocker.dpc.service.ParallelIntegrationService;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

@RestController
@RequestMapping("/v1")
public class ComputeController {

    private static final int MAX_N = 500_000_000;

    private static final Set<Integer> ALLOWED_WORKERS =
            Set.of(1, 2, 4, 8);

    private final ParallelIntegrationService integrationService;

    public ComputeController(
            ParallelIntegrationService integrationService
    ) {
        this.integrationService = integrationService;
    }

    @PostMapping("/compute")
    public ComputeResponse compute(
            @RequestBody ComputeRequest request
    ) {

        validate(request);

        IntegrationMethod method;

        try {

            method = IntegrationMethod.fromApiValue(
                    request.method()
            );

        } catch (IllegalArgumentException e) {

            throw badRequest(e.getMessage());
        }

        AccumulationMode accumulationMode;

        try {

            accumulationMode = AccumulationMode.fromApiValue(
                    request.accumulationMode()
            );

        } catch (IllegalArgumentException e) {

            throw badRequest(e.getMessage());
        }

        String order = request.order().trim().toLowerCase();

        if (!order.equals("sequential")) {

            throw badRequest("order must be sequential");
        }

        IntegrationResult result = integrationService.integrate(
                request.a(),
                request.b(),
                request.n(),
                request.workers(),
                method,
                accumulationMode
        );

        return new ComputeResponse(
                result.value(),
                result.reference(),
                result.error(),
                result.wallSeconds(),
                request.workers(),
                request.n(),
                method.getApiValue(),
                order,
                accumulationMode.getApiValue(),
                request.a(),
                request.b()
        );
    }

    private void validate(ComputeRequest request) {

        if (request.a() == null || request.b() == null) {

            throw badRequest("Both a and b are required");
        }

        if (!Double.isFinite(request.a())
                || !Double.isFinite(request.b())) {

            throw badRequest("a and b must be finite numbers");
        }

        if (request.a() < 0
                || request.b() > IntegrationFunction.T
                || request.b() <= request.a()) {

            throw badRequest(
                    "The interval must satisfy 0 <= a < b <= 14"
            );
        }

        if (request.n() == null
                || request.n() < 1
                || request.n() > MAX_N) {

            throw badRequest(
                    "n must be between 1 and " + MAX_N
            );
        }

        if (request.workers() == null
                || !ALLOWED_WORKERS.contains(request.workers())) {

            throw badRequest(
                    "workers must be 1, 2 or 4"
            );
        }

        if (request.method() == null) {

            throw badRequest("method is required");
        }

        if (request.order() == null) {

            throw badRequest("order is required");
        }

        if (request.method().equalsIgnoreCase("simpson")
                && request.n() % 2 != 0) {

            throw badRequest(
                    "n must be even for Simpson method"
            );
        }
    }

    private ApiException badRequest(String detail) {

        return new ApiException(
                HttpStatus.BAD_REQUEST,
                "Invalid compute request",
                detail
        );
    }
}