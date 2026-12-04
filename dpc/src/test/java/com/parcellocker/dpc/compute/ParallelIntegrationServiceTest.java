package com.parcellocker.dpc.compute;

import com.parcellocker.dpc.service.ParallelIntegrationService;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParallelIntegrationServiceTest {

    private final ParallelIntegrationService service =
            new ParallelIntegrationService();

    private final IntegrationFunction function =
            new IntegrationFunction();

    @Test
    void allMethodsMustProduceCorrectResult() {

        double a = 0.0;
        double b = 14.0;

        int n = 100_000;

        int[] workersList = {1, 2, 4, 8};

        for (IntegrationMethod method :
                IntegrationMethod.values()) {

            for (int workers : workersList) {

                IntegrationResult result = service.integrate(
                        a,
                        b,
                        n,
                        workers,
                        method
                );

                // Перевіряємо еталон.
                assertEquals(
                        1372.0 / 3.0,
                        result.reference(),
                        1e-10
                );

                // Перевіряємо похибку методу.
                double theoreticalError = switch (method) {

                    case MIDPOINT ->
                            Math.pow(b - a, 3)
                                    / (12.0 * n * n);

                    case TRAPEZOID ->
                            Math.pow(b - a, 3)
                                    / (6.0 * n * n);

                    case SIMPSON ->
                            0.0;
                };

                double allowedError =
                        theoreticalError + 1e-9;

                assertTrue(
                        result.error() <= allowedError,
                        "Incorrect result for method="
                                + method
                                + ", workers="
                                + workers
                                + ", actual error="
                                + result.error()
                );

                // Час має бути додатним.
                assertTrue(result.wallSeconds() > 0);

                System.out.println(
                        "Method: " + method
                                + ", Workers: " + workers
                                + ", Value: " + result.value()
                                + ", Reference: " + result.reference()
                                + ", Error: " + result.error()
                                + ", Time: " + result.wallSeconds()
                );
            }
        }
    }
}
