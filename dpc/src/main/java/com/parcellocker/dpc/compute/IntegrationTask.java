package com.parcellocker.dpc.compute;

import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;

public class IntegrationTask implements Callable<Double> {

    private final IntegrationFunction function;
    private final IntegrationMethod method;
    private final AccumulationMode accumulationMode;

    private final SharedAccumulator sharedAccumulator;
    private final CyclicBarrier firstUpdateBarrier;

    private final double a;
    private final double h;

    private final int fromInclusive;
    private final int toExclusive;

    // false: сумуємо від fromInclusive до toExclusive,
    // true: у зворотному порядку.
    private final boolean reverse;

    public IntegrationTask(
            IntegrationFunction function,
            IntegrationMethod method,
            AccumulationMode accumulationMode,
            SharedAccumulator sharedAccumulator,
            CyclicBarrier firstUpdateBarrier,
            double a,
            double h,
            int fromInclusive,
            int toExclusive,
            boolean reverse
    ) {
        this.function = function;
        this.method = method;
        this.accumulationMode = accumulationMode;
        this.sharedAccumulator = sharedAccumulator;
        this.firstUpdateBarrier = firstUpdateBarrier;
        this.a = a;
        this.h = h;
        this.fromInclusive = fromInclusive;
        this.toExclusive = toExclusive;
        this.reverse = reverse;
    }

    @Override
    public Double call() throws Exception {

        // Режим 1: спільна сума без блокування.
        if (accumulationMode == AccumulationMode.SHARED_UNSAFE) {
            return calculateUnsafe();
        }

        int count = toExclusive - fromInclusive;

        // Режим 2: спільна сума з блокуванням.
        if (accumulationMode == AccumulationMode.SHARED_LOCKED) {

            for (int k = 0; k < count; k++) {

                sharedAccumulator.addLocked(
                        contributionAt(indexAt(k))
                );
            }

            return 0.0;
        }

        // Режим 3: локальна сума.
        double localSum = 0.0;

        for (int k = 0; k < count; k++) {

            localSum += contributionAt(indexAt(k));
        }

        return localSum;
    }

    /**
     * k-й за порядком сумування індекс у діапазоні цього виконавця.
     */
    private int indexAt(int k) {

        return reverse
                ? toExclusive - 1 - k
                : fromInclusive + k;
    }

    /**
     * Контрольований експеримент із втратою оновлень.
     *
     * Усі виконавці спочатку читають старе значення суми.
     * CyclicBarrier очікує, поки всі виконавці прочитають його.
     *
     * Потім кожен записує старе значення + власний внесок.
     * Записи перезаписують один одного.
     *
     * Бар'єр НЕ захищає операцію додавання.
     */
    private Double calculateUnsafe() throws Exception {

        int count = toExclusive - fromInclusive;

        boolean hasWork = count > 0;

        double observedValue = 0.0;
        double firstContribution = 0.0;

        if (hasWork) {

            firstContribution = contributionAt(indexAt(0));

            // Читаємо спільну суму до синхронізації.
            observedValue = sharedAccumulator.getValue();
        }

        // Усі завдання мають дійти до цієї точки.
        // До завершення бар'єра жоден виконавець
        // ще не записав своє перше оновлення.
        firstUpdateBarrier.await();

        if (!hasWork) {
            return 0.0;
        }

        // Перше оновлення на основі застарілого значення.
        sharedAccumulator.setValue(
                observedValue + firstContribution
        );

        // Решта додавань також не захищена.
        for (int k = 1; k < count; k++) {

            double current = sharedAccumulator.getValue();

            sharedAccumulator.setValue(
                    current + contributionAt(indexAt(k))
            );
        }

        return 0.0;
    }

    /**
     * Обчислює внесок однієї робочої одиниці.
     *
     * h не множиться тут.
     * Остаточний множник застосовується в сервісі.
     */
    private double contributionAt(int index) {

        return switch (method) {

            case MIDPOINT -> {

                double x = a + (index + 0.5) * h;

                yield function.valueAt(x);
            }

            case TRAPEZOID -> {

                double x0 = a + index * h;
                double x1 = a + (index + 1) * h;

                yield (
                        function.valueAt(x0)
                                + function.valueAt(x1)
                ) / 2.0;
            }

            case SIMPSON -> {

                int baseIndex = 2 * index;

                double x0 = a + baseIndex * h;
                double x1 = a + (baseIndex + 1) * h;
                double x2 = a + (baseIndex + 2) * h;

                yield
                        function.valueAt(x0)
                                + 4.0 * function.valueAt(x1)
                                + function.valueAt(x2);
            }
        };
    }
}
