package com.lifecycle;

import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.stereotype.Component;

@Component
public class KafkaListenerShutdownTuning {

    private static final long SHUTDOWN_TIMEOUT_MS = 10_000L;

    private final KafkaListenerEndpointRegistry registry;

    public KafkaListenerShutdownTuning(KafkaListenerEndpointRegistry registry) {
        this.registry = registry;
    }

    @EventListener
    public void configureShutdownTimeout(ContextRefreshedEvent event) {
        registry.getListenerContainers().forEach(container ->
                container.getContainerProperties()
                        .setShutdownTimeout(SHUTDOWN_TIMEOUT_MS));
    }
}
