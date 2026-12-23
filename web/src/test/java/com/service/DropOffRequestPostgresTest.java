package com.service;

import com.api.dto.DropOffRequest;
import com.db.repository.IdempotencyRequestRepository;
import com.db.repository.ParcelRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

// Run only against an explicitly named disposable PostgreSQL database.
@EnabledIfEnvironmentVariable(named = "DROP_OFF_TEST_JDBC_URL",
        matches = "jdbc:postgresql://[^/]+/dropoff_test_[A-Za-z0-9_]+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({DropOffRequestService.class, DropOffRequestPostgresTest.MapperConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DropOffRequestPostgresTest {
    @TestConfiguration(proxyBeanMethods = false)
    static class MapperConfig {
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = System.getenv("DROP_OFF_TEST_JDBC_URL");
        if (url == null || !url.matches("jdbc:postgresql://[^/]+/dropoff_test_[A-Za-z0-9_]+")) {
            throw new IllegalStateException("A disposable dropoff_test_ database is required");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("DROP_OFF_TEST_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("DROP_OFF_TEST_DB_PASSWORD"));
    }

    @Autowired DropOffRequestService service;
    @Autowired ParcelRepository parcels;
    @Autowired IdempotencyRequestRepository requests;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    private final String suffix = UUID.randomUUID().toString();
    private final String user = "test-user-" + suffix;
    private final String locker = "test-locker-" + suffix;
    private final String cell = "test-cell-" + suffix;
    private final String parcel = "test-parcel-" + suffix;
    private final String key = "test-key-" + suffix;

    @BeforeEach
    void fixture() {
        jdbc.update("INSERT INTO app_user(id,login,name,password_hash,role) VALUES (?,?,?,?, 'user')",
                user, user, user, "unused");
        jdbc.update("INSERT INTO locker(id,address,tz) VALUES (?,?,?)", locker, locker, "UTC");
        jdbc.update("INSERT INTO cell(id,locker_id,size,status) VALUES (?,?,'S','reserved')", cell, locker);
        jdbc.update("""
                INSERT INTO parcel(id,sender_id,weight_g,size,cell_id,status,expires_at)
                VALUES (?,?,100,'S',?,'held',now() + interval '1 hour')
                """, parcel, user, cell);
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM idempotency_request WHERE sender_id = ?", user);
        jdbc.update("DELETE FROM parcel WHERE id = ?", parcel);
        jdbc.update("DELETE FROM cell WHERE id = ?", cell);
        jdbc.update("DELETE FROM locker WHERE id = ?", locker);
        jdbc.update("DELETE FROM app_user WHERE id = ?", user);
    }

    @Test
    void concurrentTransactionsAndFreshServiceReuseOneRequest() throws Exception {
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var task = (java.util.concurrent.Callable<DropOffRequest>) () -> {
                start.await();
                try {
                    return service.prepare(user, parcel, key);
                } catch (ResponseStatusException ex) {
                    assertEquals(409, ex.getStatusCode().value());
                    return null;
                }
            };
            var first = executor.submit(task);
            var second = executor.submit(task);
            start.countDown();
            var a = first.get(30, TimeUnit.SECONDS);
            var b = second.get(30, TimeUnit.SECONDS);
            var saved = a != null ? a : b;
            assertNotNull(saved);
            if (a != null && b != null) assertEquals(a, b);
            // A fresh service instance reads the committed mapping in a new transaction.
            var fresh = new DropOffRequestService(parcels, requests, mapper);
            var replay = new TransactionTemplate(transactions).execute(
                    status -> fresh.prepare(user, parcel, key));
            assertEquals(saved, replay);
            assertEquals(1, jdbc.queryForObject(
                    "SELECT count(*) FROM idempotency_request WHERE sender_id = ?", Integer.class, user));
        }
    }
}
