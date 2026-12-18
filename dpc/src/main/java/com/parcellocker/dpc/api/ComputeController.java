package com.parcellocker.dpc.api;

import com.parcellocker.dpc.compute.AccumulationMode;
import com.parcellocker.dpc.compute.IntegrationMethod;
import com.parcellocker.dpc.compute.IntegrationResult;
import com.parcellocker.dpc.service.ParallelIntegrationService;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/v1")
public class ComputeController {

    private static final int MAX_N = 500_000_000;

    // Скільки останніх розрахунків пам'ятаємо для GET /v1/compute/{id}.
    private static final int MAX_JOBS = 1000;

    private static final Set<Integer> ALLOWED_WORKERS =
            Set.of(1, 2, 4, 8);

    private final ParallelIntegrationService integrationService;

    private final Map<String, ComputeJobResponse> jobs =
            Collections.synchronizedMap(
                    new LinkedHashMap<String, ComputeJobResponse>() {
                        @Override
                        protected boolean removeEldestEntry(
                                Map.Entry<String, ComputeJobResponse> eldest
                        ) {
                            return size() > MAX_JOBS;
                        }
                    }
            );

    public ComputeController(
            ParallelIntegrationService integrationService
    ) {
        this.integrationService = integrationService;
    }

    @PostMapping("/compute")
    public ComputeJobResponse compute(
            @RequestBody ComputeRequest request
    ) {

        validate(request);

        // method необов'язковий: за замовчуванням середні прямокутники.
        IntegrationMethod method;

        try {

            method = IntegrationMethod.fromApiValue(
                    request.method() == null || request.method().isBlank()
                            ? "midpoint"
                            : request.method().trim()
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

        // order необов'язковий: forward (або sequential) — з початку
        // до кінця, reverse — у зворотному порядку.
        String order = request.order() == null || request.order().isBlank()
                ? "forward"
                : request.order().trim().toLowerCase();

        boolean reverse;

        switch (order) {
            case "forward", "sequential" -> reverse = false;
            case "reverse" -> reverse = true;
            default -> throw badRequest(
                    "order must be forward, reverse or sequential"
            );
        }

        IntegrationResult result = integrationService.integrate(
                request.a(),
                request.b(),
                request.n(),
                request.workers(),
                method,
                accumulationMode,
                reverse
        );

        ComputeResponse body = new ComputeResponse(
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

        ComputeJobResponse job = new ComputeJobResponse(
                UUID.randomUUID().toString(),
                "done",
                body
        );

        jobs.put(job.id(), job);

        return job;
    }

    @GetMapping("/compute/{id}")
    public ComputeJobResponse getJob(@PathVariable String id) {

        ComputeJobResponse job = jobs.get(id);

        if (job == null) {

            throw new ApiException(
                    HttpStatus.NOT_FOUND,
                    "Compute job not found",
                    "No compute job " + id
            );
        }

        return job;
    }

    private void validate(ComputeRequest request) {

        if (request.a() == null || request.b() == null) {

            throw badRequest("Both a and b are required");
        }

        if (!Double.isFinite(request.a())
                || !Double.isFinite(request.b())) {

            throw badRequest("a and b must be finite numbers");
        }

        // Формула первісної працює для будь-якого проміжку,
        // тому обмежуємо лише порядок меж.
        if (request.b() <= request.a()) {

            throw badRequest("b must be greater than a");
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
                    "workers must be 1, 2, 4 or 8"
            );
        }

        if (request.method() != null
                && request.method().trim().equalsIgnoreCase("simpson")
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