package com.parcellocker.dpc.compute;

public class IntegrationFunction {

    // Коефіцієнт A для нашої теми C11.
    public static final double A = 1.0;

    // Кількість годин у розрахунковому дні.
    public static final double T = 14.0;

    /**
     * Значення функції:
     * lambda(t) = A * t * (T - t)
     */
    public double valueAt(double t) {
        return A * t * (T - t);
    }

    /**
     * Первісна:
     * F(t) = A * (T * t^2 / 2 - t^3 / 3)
     */
    public double antiderivativeAt(double t) {
        return A * (
                T * t * t / 2.0
                        - t * t * t / 3.0
        );
    }

    /**
     * Точне значення визначеного інтеграла.
     */
    public double exactIntegral(double a, double b) {
        return antiderivativeAt(b) - antiderivativeAt(a);
    }
}