package com.parcellocker.dpc.service;

import com.parcellocker.dpc.compute.AccumulationMode;
import com.parcellocker.dpc.compute.IntegrationFunction;
import com.parcellocker.dpc.compute.IntegrationMethod;
import com.parcellocker.dpc.compute.IntegrationResult;
import com.parcellocker.dpc.compute.IntegrationTask;
import com.parcellocker.dpc.compute.SharedAccumulator;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

@Service
public class ParallelIntegrationService {

    private final IntegrationFunction function =
            new IntegrationFunction();

    /**
     * Старий метод зберігаємо для сумісності
     * з попередніми тестами О2.1.
     *
     * За замовчуванням використовується LOCAL.
     */
    public IntegrationResult integrate(
            double a,
            double b,
            int n,
            int workers,
            IntegrationMethod method
    ) {
        return integrate(
                a,
                b,
                n,
                workers,
                method,
                AccumulationMode.LOCAL
        );
    }

    /**
     * Метод із вибором режиму накопичення (порядок сумування прямий).
     */
    public IntegrationResult integrate(
            double a,
            double b,
            int n,
            int workers,
            IntegrationMethod method,
            AccumulationMode accumulationMode
    ) {
        return integrate(
                a,
                b,
                n,
                workers,
                method,
                accumulationMode,
                false
        );
    }

    /**
     * Основний метод: режим накопичення та порядок сумування.
     * reverse = true — кожен виконавець іде від кінця свого
     * діапазону до початку, а локальні суми додаються у зворотному
     * порядку виконавців.
     */
    public IntegrationResult integrate(
            double a,
            double b,
            int n,
            int workers,
            IntegrationMethod method,
            AccumulationMode accumulationMode,
            boolean reverse
    ) {

        // Для Сімпсона робоча одиниця — пара інтервалів.
        int workUnits = method == IntegrationMethod.SIMPSON
                ? n / 2
                : n;

        double h = (b - a) / n;

        long startTime = System.nanoTime();

        ExecutorService executor =
                Executors.newFixedThreadPool(workers);

        // У режимі LOCAL акумулятор не потрібний.
        SharedAccumulator sharedAccumulator =
                accumulationMode == AccumulationMode.LOCAL
                        ? null
                        : new SharedAccumulator();

        // Бар'єр потрібний лише для демонстрації гонки.
        CyclicBarrier firstUpdateBarrier =
                accumulationMode == AccumulationMode.SHARED_UNSAFE
                        ? new CyclicBarrier(workers)
                        : null;

        try {

            List<Future<Double>> futures =
                    new ArrayList<>(workers);

            // Розподіляємо роботу між виконавцями.
            for (int worker = 0; worker < workers; worker++) {

                int from = (int) (
                        (long) worker * workUnits / workers
                );

                int to = (int) (
                        (long) (worker + 1) * workUnits / workers
                );

                IntegrationTask task = new IntegrationTask(
                        function,
                        method,
                        accumulationMode,
                        sharedAccumulator,
                        firstUpdateBarrier,
                        a,
                        h,
                        from,
                        to,
                        reverse
                );

                futures.add(executor.submit(task));
            }

            double totalSum = 0.0;

            // Чекаємо на виконання всіх завдань.
            // За reverse локальні суми додаємо з останньої до першої.
            for (int k = 0; k < futures.size(); k++) {

                Future<Double> future = futures.get(
                        reverse ? futures.size() - 1 - k : k
                );

                double partialResult = future.get();

                // Лише LOCAL повертає власну локальну суму.
                if (accumulationMode == AccumulationMode.LOCAL) {

                    totalSum += partialResult;
                }
            }

            // Для двох режимів спільної суми читаємо
            // результат із загального акумулятора.
            if (accumulationMode != AccumulationMode.LOCAL) {

                totalSum = sharedAccumulator.getValue();
            }

            // Застосовуємо кінцевий множник.
            double factor =
                    method == IntegrationMethod.SIMPSON
                            ? h / 3.0
                            : h;

            double value = totalSum * factor;

            // Незалежний еталон.
            double reference = function.exactIntegral(a, b);

            double error = Math.abs(value - reference);

            executor.shutdown();

            double wallSeconds =
                    (System.nanoTime() - startTime)
                            / 1_000_000_000.0;

            return new IntegrationResult(
                    value,
                    reference,
                    error,
                    wallSeconds
            );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            throw new IllegalStateException(
                    "Integration was interrupted",
                    e
            );

        } catch (ExecutionException e) {

            throw new IllegalStateException(
                    "An integration worker failed",
                    e.getCause()
            );

        } finally {

            if (!executor.isShutdown()) {
                executor.shutdownNow();
            }
        }
    }
}