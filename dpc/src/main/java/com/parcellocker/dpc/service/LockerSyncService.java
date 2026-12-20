package com.parcellocker.dpc.service;

import com.parcellocker.dpc.repository.LockerSnapshotStore;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(
        name = "app.locker-sync.enabled",
        havingValue = "true"
)
public class LockerSyncService {

    private static final Logger log =
            LoggerFactory.getLogger(LockerSyncService.class);

    private final LockerSnapshotClient client;
    private final LockerSnapshotStore store;
    private final long retryDelayMs;

    private volatile boolean ready = false;
    private volatile Thread worker;

    public LockerSyncService(
            LockerSnapshotClient client,
            LockerSnapshotStore store,
            @Value("${app.locker-sync.retry-delay-ms}")
            long retryDelayMs) {

        if (retryDelayMs <= 0) {
            throw new IllegalArgumentException(
                    "Invalid locker synchronization retry delay");
        }

        this.client = client;
        this.store = store;
        this.retryDelayMs = retryDelayMs;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {

        worker = Thread.ofPlatform()
                .name("locker-sync")
                .daemon(true)
                .start(this::synchronize);
    }

    private void synchronize() {

        log.info("DPC_LOCKER_SYNC_STARTED");

        while (!Thread.currentThread().isInterrupted()) {

            try {

                var rows = client.fetch();

                store.synchronize(rows);

                ready = true;

                log.info(
                        "DPC_LOCKER_SYNC_SUCCEEDED rows={}",
                        rows.size());

                return;

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();
                return;

            } catch (Exception e) {

                log.warn(
                        "DPC_LOCKER_SYNC_FAILED retry_ms={} reason={}",
                        retryDelayMs,
                        e.getMessage());
            }

            try {

                Thread.sleep(retryDelayMs);

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    public boolean isReady() {
        return ready;
    }

    public boolean containsResource(
            String lockerId,
            String size) {

        return ready
                && store.existsManagedResource(lockerId, size);
    }

    @PreDestroy
    public void stop() {

        if (worker != null) {
            worker.interrupt();
        }
    }
}
