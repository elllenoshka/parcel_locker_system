package com.service;

import com.db.entity.NotificationEntity;
import com.db.entity.OutboxEventEntity;
import com.db.repository.NotificationRepository;
import com.db.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
public class NotificationCreationService {

    private final NotificationRepository notificationRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;

    public NotificationCreationService(
            NotificationRepository notificationRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            JdbcTemplate jdbcTemplate
    ) {
        this.notificationRepository = notificationRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void create(
            String userId,
            String eventId,
            String type,
            String operationId,
            JsonNode payload
    ) {
        NotificationEntity notification = new NotificationEntity();
        notification.setId(UUID.randomUUID().toString());
        notification.setUserId(userId);
        notification.setPosition(nextNotificationPosition(userId));
        notification.setEventId(eventId);
        notification.setType(type);
        notification.setPayload(payload.toString());
        notification.setCreatedAt(
                OffsetDateTime.now(ZoneOffset.UTC)
        );

        notificationRepository.save(notification);

        ObjectNode eventPayload = objectMapper.createObjectNode();
        eventPayload.put("notificationId", notification.getId());
        eventPayload.put("position", Long.toString(notification.getPosition()));
        eventPayload.put("userId", notification.getUserId());
        eventPayload.put("eventId", notification.getEventId());
        eventPayload.put("type", notification.getType());
        eventPayload.set("payload", payload);

        OutboxEventEntity outboxEvent = new OutboxEventEntity(
                UUID.randomUUID().toString(),
                operationId,
                "notification.created",
                "notification",
                notification.getId(),
                1L,
                eventPayload.toString()
        );

        outboxEventRepository.save(outboxEvent);
    }

    private long nextNotificationPosition(String userId) {
        Long position = jdbcTemplate.queryForObject("""
                INSERT INTO notification_position_counter (user_id, last_position)
                VALUES (?, 1)
                ON CONFLICT (user_id) DO UPDATE
                SET last_position = notification_position_counter.last_position + 1
                RETURNING last_position
                """, Long.class, userId);

        if (position == null) {
            throw new IllegalStateException(
                    "Could not allocate notification position"
            );
        }

        return position;
    }
}