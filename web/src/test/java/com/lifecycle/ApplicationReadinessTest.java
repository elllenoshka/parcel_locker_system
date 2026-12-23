package com.lifecycle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApplicationReadinessTest {

    private final ApplicationReadiness readiness = new ApplicationReadiness();

    @Test
    void startsUnreadyBecomesReadyAndThenDrains() {
        assertFalse(readiness.isReady());
        assertEquals(ApplicationReadiness.State.STARTING, readiness.getState());

        readiness.onApplicationReady(null);
        assertTrue(readiness.isReady());
        assertEquals(ApplicationReadiness.State.ACCEPTING, readiness.getState());

        readiness.beginDraining();
        assertFalse(readiness.isReady());
        assertEquals(ApplicationReadiness.State.DRAINING, readiness.getState());
    }

    @Test
    void drainingCannotBeRevertedByLateReadyEvent() {
        readiness.beginDraining();
        readiness.onApplicationReady(null);

        assertFalse(readiness.isReady());
        assertEquals(ApplicationReadiness.State.DRAINING, readiness.getState());
    }
}
