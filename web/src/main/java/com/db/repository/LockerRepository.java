package com.db.repository;

import com.db.entity.LockerEntity;
import com.db.projection.CellSnapshotProjection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface LockerRepository extends JpaRepository<LockerEntity, String> {
    @Query(value = """
            Select l.id AS lockerId, 
            c.size as size, 
            Count(*) as total, 
            Sum(Case When c.status = 'occupied' then 1 else 0 end) as used
            From locker l join cell c on l.id=c.locker_id
            where c.status<>'out_of_service'
            GROUP BY l.id, c.size
            ORDER BY l.id, c.size
            """, nativeQuery = true)
    List<CellSnapshotProjection> getLockerSnapshot();

}
