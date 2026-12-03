package com.parcellocker.dpc.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import com.parcellocker.dpc.api.DropOffRequest;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DropOffQueue {

    private static final Logger log =
            LoggerFactory.getLogger(DropOffQueue.class);

    private final BlockingQueue<DropOffRequest> queue;

    private final int workers;
    private final int capacity;

    private final DropOffProcessor processor;

    private final List<Thread> threads = new ArrayList<>();

    // Кількість обробників, які зараз виконують завдання.
    private final AtomicInteger activeWorkers = new AtomicInteger(0);

    // Максимальна кількість одночасно активних обробників.
    private final AtomicInteger maxActiveWorkers = new AtomicInteger(0);

    public DropOffQueue(
            @Value("${app.queue-capacity}") int capacity,
            @Value("${app.workers}") int workers,
            DropOffProcessor processor) {

        if (capacity < 1) {
            throw new IllegalArgumentException(
                    "QUEUE_CAPACITY must be greater than 0");
        }

        if (workers < 1) {
            throw new IllegalArgumentException(
                    "WORKERS must be greater than 0");
        }

        this.capacity = capacity;
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.workers = workers;
        this.processor = processor;
    }

    @PostConstruct
    void start() {

        for (int i = 1; i <= workers; i++) {

            int workerId = i;

            Thread thread = Thread.ofPlatform()
                    .name("drop-worker-" + workerId)
                    .daemon(true)
                    .start(() -> workerLoop(workerId));

            threads.add(thread);
        }

        log.info(
                "DPC_WORKERS_STARTED count={} queue_capacity={}",
                workers,
                capacity
        );
    }

    @PreDestroy
    void stop() {
        threads.forEach(Thread::interrupt);
    }

    /**
     * Неблокуюче додавання запиту.
     * Якщо черга заповнена, повертає false.
     */
    public boolean offer(DropOffRequest request) {
        return queue.offer(request);
    }

    public boolean isFull() {
        return queue.remainingCapacity() == 0;
    }

    private void workerLoop(int workerId) {

        log.info("DPC_WORKER_READY worker={}", workerId);

        while (!Thread.currentThread().isInterrupted()) {

            try {

                // Якщо черга порожня, потік блокується та очікує.
                DropOffRequest request = queue.take();

                int active = activeWorkers.incrementAndGet();

                int maxActive = maxActiveWorkers.accumulateAndGet(
                        active,
                        Math::max
                );

                log.info(
                        "DPC_WORKER_BEGIN worker={} drop_id={} active_workers={} max_active_workers={}",
                        workerId,
                        request.dropId(),
                        active,
                        maxActive
                );

                try {
                    processor.process(request);
                } finally {

                    int activeAfter = activeWorkers.decrementAndGet();

                    log.info(
                            "DPC_WORKER_END worker={} drop_id={} active_workers={}",
                            workerId,
                            request.dropId(),
                            activeAfter
                    );
                }

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();
                break;

            } catch (RuntimeException e) {

                log.error(
                        "worker {} error",
                        workerId,
                        e
                );
            }
        }

        log.info("DPC_WORKER_STOPPED worker={}", workerId);
    }
}