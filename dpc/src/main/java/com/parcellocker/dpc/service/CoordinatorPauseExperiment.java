package com.parcellocker.dpc.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeUnit;

import com.parcellocker.dpc.api.DropOffRequest;
import com.parcellocker.dpc.repository.LockerCellRepository.Counter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("lr6-pause-experiment")
@ConditionalOnProperty(
        name = "app.coordinator-enabled",
        havingValue = "true")
public class CoordinatorPauseExperiment {

    private static final String LOCKER = "locker-lr6-pause";

    private static final String OLD_REQUEST = "lr6-pause-old";
    private static final String NEW_REQUEST = "lr6-pause-new";

    private static final Path DIRECTORY =
            Path.of("/tmp/dpc-lr6-pause");

    private final boolean unprotected;

    public CoordinatorPauseExperiment(
            @Value("${app.coordinator-experiment-unprotected:false}")
            boolean unprotected) {

        this.unprotected = unprotected;

        System.out.println(
                "DPC_LR6_EXPERIMENT unprotected=" + unprotected
        );
    }

    private boolean controlled(DropOffRequest request) {

        return LOCKER.equals(request.lockerId())
                && "M".equals(request.size())
                && (OLD_REQUEST.equals(request.dropId())
                || NEW_REQUEST.equals(request.dropId()));
    }

    public boolean bypassFencing(DropOffRequest request) {

        return unprotected && controlled(request);
    }

    public void beforeAllocation(
            DropOffRequest request,
            String owner,
            long generation) {

        if (!controlled(request)
                || !OLD_REQUEST.equals(request.dropId())) {
            return;
        }

        if (generation <= 0) {
            throw new IllegalStateException(
                    "Experiment requires a valid captured generation"
            );
        }

        awaitRelease(
                "old-permit",
                owner + " " + generation
        );
    }

    public void afterCounterRead(
            DropOffRequest request,
            Counter counter) {

        if (!controlled(request)) {
            return;
        }

        String state = counter.used() + " " + counter.total();

        if (NEW_REQUEST.equals(request.dropId())) {

            awaitRelease("new-read", state);

        } else if (unprotected) {

            awaitRelease("old-read", state);
        }
    }

    private void awaitRelease(
            String gate,
            String evidence) {

        try {

            Files.createDirectories(DIRECTORY);

            Path ready = DIRECTORY.resolve(gate + ".ready");
            Path release = DIRECTORY.resolve(gate + ".release");

            Path temporary = Files.createTempFile(
                    DIRECTORY, gate, ".tmp");

            Files.writeString(temporary, evidence + "\n");

            Files.move(
                    temporary,
                    ready,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
            );

            System.out.println(
                    "DPC_LR6_GATE_READY gate=" + gate
                            + " evidence=" + evidence
            );

            System.out.flush();

            long deadline = System.nanoTime()
                    + TimeUnit.SECONDS.toNanos(120);

            while (!Files.exists(release)) {

                if (System.nanoTime() >= deadline) {
                    throw new IllegalStateException(
                            "Experiment gate timed out: " + gate
                    );
                }

                Thread.sleep(100);
            }

            System.out.println(
                    "DPC_LR6_GATE_RELEASED gate=" + gate
            );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            throw new IllegalStateException(
                    "Experiment interrupted", e
            );

        } catch (IOException e) {

            throw new IllegalStateException(
                    "Experiment gate failed", e
            );
        }
    }
}
