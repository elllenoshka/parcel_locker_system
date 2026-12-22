package com.service;

import com.api.dto.DropOffResultType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kafka.DropOffResultConsumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class DropOffResultConsumerTest {
    private final DropOffResultService service = mock(DropOffResultService.class);
    private final DropOffResultConsumer consumer =
            new DropOffResultConsumer(new ObjectMapper(), service);

    private ConsumerRecord<String, String> record(String type, String payload) {
        var record = new ConsumerRecord<String, String>("parcel-events", 0, 0, "parcel", payload);
        record.headers().add("event_type", type.getBytes(StandardCharsets.UTF_8));
        record.headers().add("event_id", "event".getBytes(StandardCharsets.UTF_8));
        return record;
    }

    @ParameterizedTest
    @EnumSource(DropOffResultType.class)
    void forwardsSupportedResults(DropOffResultType type) {
        String payload = """
                {"dropId":"drop","parcelId":"parcel","lockerId":"locker",
                 "cellSize":"M","reasonCode":"REASON"}
                """;
        consumer.consume(record(type.eventType(), payload));
        verify(service).process("event", type, "drop", "parcel", "locker", "M",
                type.isFailure() ? "REASON" : null);
    }

    @Test
    void failureWithoutReasonIsRejected() {
        String payload = """
                {"dropId":"drop","parcelId":"parcel","lockerId":"locker","cellSize":"M"}
                """;
        assertThrows(IllegalStateException.class,
                () -> consumer.consume(record("drop_off.failed", payload)));
        verifyNoInteractions(service);
    }

    @Test
    void unrelatedEventsAreIgnored() {
        consumer.consume(record("pickup_code.issue.requested", "{}"));
        verifyNoInteractions(service);
    }
}
