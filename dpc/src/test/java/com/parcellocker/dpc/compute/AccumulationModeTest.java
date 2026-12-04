package com.parcellocker.dpc.compute;

import com.parcellocker.dpc.service.ParallelIntegrationService;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AccumulationModeTest {

    private final ParallelIntegrationService service =
            new ParallelIntegrationService();

    private static final double A = 0.0;
    private static final double B = 14.0;

    private static final int N = 100_000;
    private static final int WORKERS = 4;

    /**
     * Захищені варіанти повинні відповідати еталону.
     */
    @Test
    void protectedModesMustMatchReference() {

        for (IntegrationMethod method :
                IntegrationMethod.values()) {

            double theoreticalError =
                    calculateTheoreticalError(method);

            double allowedError =
                    theoreticalError + 1e-9;

            for (AccumulationMode mode :
                    new AccumulationMode[]{
                            AccumulationMode.LOCAL,
                            AccumulationMode.SHARED_LOCKED
                    }) {

                IntegrationResult result = service.integrate(
                        A,
                        B,
                        N,
                        WORKERS,
                        method,
                        mode
                );

                assertTrue(
                        result.error() <= allowedError,
                        "Incorrect result: method="
                                + method
                                + ", mode="
                                + mode
                                + ", error="
                                + result.error()
                );

                System.out.println(
                        "Method: " + method
                                + ", Mode: " + mode
                                + ", Value: " + result.value()
                                + ", Reference: " + result.reference()
                                + ", Error: " + result.error()
                                + ", Time: " + result.wallSeconds()
                );
            }
        }
    }

    /**
     * Незахищений варіант повинен демонструвати
     * втрату оновлень у контрольованому досліді.
     */
    @Test
    void unsafeModeMustDemonstrateLostUpdates() {

        IntegrationResult result = service.integrate(
                A,
                B,
                N,
                WORKERS,
                IntegrationMethod.MIDPOINT,
                AccumulationMode.SHARED_UNSAFE
        );

        System.out.println(
                "UNSAFE MODE"
                        + ", Value: " + result.value()
                        + ", Reference: " + result.reference()
                        + ", Error: " + result.error()
        );

        // У контрольованому досліді чотири виконавці
        // втрачають частину перших оновлень.
        assertTrue(
                result.error() > 1e-4,
                "Expected visible loss of updates, but error was "
                        + result.error()
        );
    }

    private double calculateTheoreticalError(
            IntegrationMethod method
    ) {

        double intervalLength = B - A;

        return switch (method) {

            case MIDPOINT ->
                    Math.pow(intervalLength, 3)
                            / (12.0 * N * N);

            case TRAPEZOID ->
                    Math.pow(intervalLength, 3)
                            / (6.0 * N * N);

            case SIMPSON -> 0.0;
        };
    }
}