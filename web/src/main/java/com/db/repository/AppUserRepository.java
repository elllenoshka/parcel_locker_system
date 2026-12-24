
package com.db.repository;

import com.db.entity.AppUserEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AppUserRepository
        extends JpaRepository<AppUserEntity, String> {

    Optional<AppUserEntity> findByLogin(String login);

    boolean existsByIdAndRole(String id, String role);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1
                FROM app_user
                WHERE login = :login
                  AND password_hash = crypt(:password, password_hash)
            )
            """, nativeQuery = true)
    boolean verifyPassword(
            @Param("login") String login,
            @Param("password") String password
    );

    @Query(value = """
        SELECT phone
        FROM app_user
        WHERE id = :userId
        """, nativeQuery = true)
    Optional<String> findPhoneByUserId(
            @Param("userId") String userId
    );

    @Query(value = """
    SELECT EXISTS (
            Select 1
            From app_user
            where id = :userId and role='staff'
        )
    """, nativeQuery = true)
    boolean findStaffByUserId(
            @Param("userId") String userId
    );
}
