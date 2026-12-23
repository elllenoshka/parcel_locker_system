package com.lifecycle;

import com.api.WsConnectionHandler;
import com.service.OutboxPublisherService;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

class GracefulShutdownCoordinatorTest {

    @Test
    void drainsHttpAndOutboxBeforeStoppingKafkaAndClosingSockets() {
        var readiness = new ApplicationReadiness();
        readiness.onApplicationReady(null);
        var outbox = mock(OutboxPublisherService.class);
        var registry = mock(KafkaListenerEndpointRegistry.class);
        var sockets = mock(WsConnectionHandler.class);
        var coordinator = new GracefulShutdownCoordinator(
                readiness, outbox, registry, sockets);

        coordinator.onContextClosed(new ContextClosedEvent(new GenericApplicationContext()));

        assertFalse(readiness.isReady());
        var order = inOrder(outbox, registry, sockets);
        order.verify(outbox).stopAndAwait();
        order.verify(registry).stop();
        order.verify(sockets).closeAllForShutdown();
    }
}
