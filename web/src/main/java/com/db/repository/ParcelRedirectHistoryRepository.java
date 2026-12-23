package com.db.repository;

import com.db.entity.ParcelRedirectHistoryEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ParcelRedirectHistoryRepository
        extends JpaRepository<ParcelRedirectHistoryEntity, String> {
}
