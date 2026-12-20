package com.db.repository;

import com.db.entity.NotificationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface NotificationRepository
        extends JpaRepository<NotificationEntity, String> {

    @Query("select coalesce(max(n.position), 0) from NotificationEntity n where n.userId = :userId")
    long findHeadPosition(@Param("userId") String userId);

    List<NotificationEntity> findByUserIdAndPositionGreaterThanAndPositionLessThanEqualOrderByPositionAsc(
            String userId, long after, long through, Pageable pageable
    );
}
