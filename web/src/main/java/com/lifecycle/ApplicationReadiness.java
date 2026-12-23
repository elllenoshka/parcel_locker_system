package com.lifecycle;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicReference;

@Component
public class ApplicationReadiness {

    public enum State {
        STARTING,
        ACCEPTING,
        DRAINING
    }

    private final AtomicReference<State> state =
            new AtomicReference<>(State.STARTING);

    @EventListener
    public void onApplicationReady(ApplicationReadyEvent event) {
        state.compareAndSet(State.STARTING, State.ACCEPTING);
    }

    public void beginDraining() {
        state.set(State.DRAINING);
    }

    public boolean isReady() {
        return state.get() == State.ACCEPTING;
    }

    public State getState() {
        return state.get();
    }
}
