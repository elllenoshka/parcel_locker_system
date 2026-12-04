package com.parcellocker.dpc.compute;

import java.util.concurrent.locks.ReentrantLock;

public class SharedAccumulator {

    /*
     * volatile забезпечує видимість останнього значення
     * між потоками, але НЕ робить операцію += атомарною.
     */
    private volatile double value = 0.0;

    private final ReentrantLock lock = new ReentrantLock();

    public double getValue() {
        return value;
    }

    public void setValue(double value) {
        this.value = value;
    }

    /**
     * Додавання з блокуванням.
     */
    public void addLocked(double contribution) {

        lock.lock();

        try {
            value += contribution;
        } finally {
            lock.unlock();
        }
    }
}