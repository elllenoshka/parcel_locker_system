package com.service;

import com.api.dto.NotificationHeadResponse;
import com.api.dto.NotificationItemResponse;
import com.api.dto.NotificationPageResponse;
import com.db.entity.NotificationEntity;
import com.db.repository.NotificationRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class NotificationService {
    private final NotificationRepository repository;
    private final ObjectMapper mapper;

    public NotificationService(NotificationRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public NotificationHeadResponse head(String userId) {
        return new NotificationHeadResponse(Long.toString(repository.findHeadPosition(userId)));
    }

    @Transactional(readOnly = true)
    public NotificationPageResponse history(String userId, long after, Long through, int limit) {
        if (after < 0 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Invalid notification history parameters");
        }
        long upper = through == null ? repository.findHeadPosition(userId) : through;
        if (upper < after) {
            throw new IllegalArgumentException("through must be greater than or equal to after");
        }
        List<NotificationEntity> rows = repository
                .findByUserIdAndPositionGreaterThanAndPositionLessThanEqualOrderByPositionAsc(
                        userId, after, upper, PageRequest.of(0, limit + 1));
        boolean hasMore = rows.size() > limit;
        List<NotificationItemResponse> items = rows.stream().limit(limit)
                .map(this::toResponse).toList();
        String nextAfter = items.isEmpty() ? Long.toString(after) : items.getLast().position();
        return new NotificationPageResponse(items, nextAfter, hasMore);
    }

    private NotificationItemResponse toResponse(NotificationEntity notification) {
        try {
            return new NotificationItemResponse(
                    notification.getId(), Long.toString(notification.getPosition()),
                    notification.getType(), mapper.readTree(notification.getPayload()),
                    notification.getCreatedAt(), notification.getReadAt());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid stored notification payload", e);
        }
    }
}
