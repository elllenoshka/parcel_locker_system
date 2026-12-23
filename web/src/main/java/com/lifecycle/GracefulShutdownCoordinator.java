package com.lifecycle;

import com.api.WsConnectionHandler;
import com.service.OutboxPublisherService;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.stereotype.Component;

@Component
public class GracefulShutdownCoordinator {

    private final ApplicationReadiness readiness;
    private final OutboxPublisherService outboxPublisher;
    private final KafkaListenerEndpointRegistry kafkaRegistry;
    private final WsConnectionHandler wsConnectionHandler;

    public GracefulShutdownCoordinator(
            ApplicationReadiness readiness,
            OutboxPublisherService outboxPublisher,
            KafkaListenerEndpointRegistry kafkaRegistry,
            WsConnectionHandler wsConnectionHandler
    ) {
        this.readiness = readiness;
        this.outboxPublisher = outboxPublisher;
        this.kafkaRegistry = kafkaRegistry;
        this.wsConnectionHandler = wsConnectionHandler;
    }

    @EventListener
    public void onContextClosed(ContextClosedEvent event) {
        readiness.beginDraining();

        try {
            // Finish the current Outbox transaction before stopping Kafka.
            outboxPublisher.stopAndAwait();
        } finally {
            try {
                // Listener methods return after their synchronous DB service calls.
                kafkaRegistry.stop();
            } finally {
                wsConnectionHandler.closeAllForShutdown();
            }
        }
    }
}
