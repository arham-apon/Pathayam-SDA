package com.pathayam.identity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration test for concurrent refresh (spec §9.3, edge case A14): two threads
 * refreshing the same token must result in exactly one success; the loser triggers
 * reuse detection and the whole family is revoked.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresInitializer.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConcurrentRefreshIT {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private static final String EMAIL = "concurrent@example.com";
    private static final String PASSWORD = "Str0ng!Passw0rd";

    private String refreshToken;
    private String familyId;

    @BeforeAll
    void registerAndLogin() throws Exception {
        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", EMAIL,
                                "password", PASSWORD,
                                "fullName", "Concurrent User",
                                "phone", "+8801700000222",
                                "roles", List.of("RIDER")))))
                .andExpect(status().isCreated());

        String login = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", EMAIL, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(login);
        refreshToken = node.get("refreshToken").asText();

        String hash = com.pathayam.identity.service.RefreshTokenFactory.sha256(refreshToken);
        familyId = jdbcTemplate.queryForObject(
                "select family_id::text from refresh_tokens where token_hash = ?",
                String.class, hash);
    }

    @Test
    void concurrentRefreshYieldsExactlyOneSuccessAndRevokesFamily() throws Exception {
        int attempts = 8;
        int successCount = runConcurrentRefreshes(attempts);
        assertThat(successCount).isEqualTo(1);

        // No token in the family remains usable (the winning token is used, all others
        // are revoked; the presented token is excluded from the revocation by design
        // because it is already unusable).
        Integer usable = jdbcTemplate.queryForObject(
                "select count(*) from refresh_tokens " +
                        "where family_id = ?::uuid and used_at is null and revoked_at is null",
                Integer.class, familyId);
        assertThat(usable).isZero();

        // Every token in the family is rejected on a later refresh.
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/auth/refresh")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("refreshToken", refreshToken))))
                    .andExpect(status().isUnauthorized());
        }
    }

    private int runConcurrentRefreshes(int n) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer>[] futures = new Future[n];
            for (int i = 0; i < n; i++) {
                futures[i] = pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    MvcResult result = mockMvc.perform(post("/auth/refresh")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(
                                            Map.of("refreshToken", refreshToken))))
                            .andReturn();
                    return result.getResponse().getStatus();
                });
            }
            start.countDown();
            int ok = 0;
            for (Future<Integer> f : futures) {
                int status = f.get(30, TimeUnit.SECONDS);
                if (status == 200) {
                    ok++;
                } else {
                    assertThat(status).isEqualTo(401);
                }
            }
            return ok;
        } finally {
            pool.shutdownNow();
        }
    }
}
