package com.db.repository;

import com.db.entity.LockerEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LockerRepository extends JpaRepository<LockerEntity, String> {

}
