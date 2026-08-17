package com.pathayam.identity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.identity.domain.RefreshToken;
import com.pathayam.identity.repository.RefreshTokenRepository;
import com.pathayam.identity.repository.UserRepository;
import com.pathayam.identity.security.SecurityConstants;
import com.pathayam.identity.service.RefreshTokenFactory;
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

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresInitializer.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IdentityEdgeCaseIT {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    UserRepository userRepository;

    @Autowired
    RefreshTokenRepository refreshTokenRepository;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    RefreshTokenFactory refreshTokenFactory;

    private static final String PASSWORD = "Str0ng!Passw0rd";

    private String register(String email, String password, String phone, Object roles) throws Exception {
        Map<String, Object> body = Map.of(
                "email", email,
                "password", password,
                "fullName", "Test User",
                "phone", phone,
                "roles", roles);
        return mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    private JsonNode loginJson(String email, String password) throws Exception {
        String body = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", email, "password", password))))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    @BeforeAll
    void seed() throws Exception {
        register("edge.rider@example.com", PASSWORD, "+8801700000001", List.of("RIDER"));
        register("edge.dual@example.com", PASSWORD, "+8801700000002", List.of("RIDER", "DRIVER"));
    }

    // ---- A2: 73+ char password -> 400 ----
    @Test
    void a2PasswordLongerThan72CharsRejected() throws Exception {
        String longPassword = "A1b2C3d4!" + "x".repeat(66);
        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "a2@example.com",
                                "password", longPassword,
                                "fullName", "A2",
                                "phone", "+8801700000102",
                                "roles", List.of("RIDER")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    // ---- A4: empty or absent roles -> 400 ----
    @Test
    void a4EmptyRolesRejected() throws Exception {
        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "a4@example.com",
                                "password", PASSWORD,
                                "fullName", "A4",
                                "phone", "+8801700000104",
                                "roles", List.of()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    void a4AbsentRolesRejected() throws Exception {
        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "a4b@example.com",
                                "password", PASSWORD,
                                "fullName", "A4b",
                                "phone", "+8801700000114"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    // ---- A5: dual role -> 201 ----
    @Test
    void a5DualRoleRegistrationAllowed() throws Exception {
        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "a5@example.com",
                                "password", PASSWORD,
                                "fullName", "A5",
                                "phone", "+8801700000105",
                                "roles", List.of("RIDER", "DRIVER")))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roles[0]").value("DRIVER"))
                .andExpect(jsonPath("$.roles[1]").value("RIDER"));
    }

    // ---- A7 + A8: lockout at 5, correct password while locked still 401 ----
    @Test
    void a7LocksAccountAfterFiveFailures() throws Exception {
        String email = "a7.lock@example.com";
        String phone = "+8801700000107";
        register(email, PASSWORD, phone, List.of("RIDER"));

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("email", email, "password", "Wrong!Pass"))))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void a8CorrectPasswordWhileLockedReturns401() throws Exception {
        String email = "a8.lock@example.com";
        String phone = "+8801700000108";
        register(email, PASSWORD, phone, List.of("RIDER"));

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("email", email, "password", "Wrong!Pass"))))
                    .andExpect(status().isUnauthorized());
        }
        // Even the correct password is rejected while locked.
        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Account temporarily locked"));
    }

    // ---- A9: login succeeds after the lock window passes ----
    @Test
    void a9LoginSucceedsAfterLockWindowPasses() throws Exception {
        String email = "a9.lock@example.com";
        String phone = "+8801700000109";
        register(email, PASSWORD, phone, List.of("RIDER"));

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("email", email, "password", "Wrong!Pass"))))
                    .andExpect(status().isUnauthorized());
        }

        jdbcTemplate.update("update users set locked_until = now() - interval '1 minute', " +
                "status = 'ACTIVE', failed_attempts = 0 where email_normalized = lower(?)", email);

        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").exists());
    }

    // ---- A10: unknown email -> 401 with the same generic message ----
    @Test
    void a10UnknownEmailReturnsGeneric401() throws Exception {
        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", "nobody@example.com", "password", "Whatever!1"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    // ---- A11/A12: refresh reuse revokes the family ----
    @Test
    void a11ReusingRefreshTokenRevokesFamily() throws Exception {
        String email = "a11.refresh@example.com";
        String phone = "+8801700000111";
        register(email, PASSWORD, phone, List.of("RIDER"));

        JsonNode login = loginJson(email, PASSWORD);
        String refreshToken = login.get("refreshToken").asText();

        String refreshed = mockMvc.perform(post("/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", refreshToken))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String successor = objectMapper.readTree(refreshed).get("refreshToken").asText();

        // Reuse of the now-used token must fail and revoke the family (A11).
        mockMvc.perform(post("/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", refreshToken))))
                .andExpect(status().isUnauthorized());

        // A12: the successor from the now-revoked family is also rejected.
        mockMvc.perform(post("/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", successor))))
                .andExpect(status().isUnauthorized());
    }

    // ---- A13: expired refresh token -> 401 ----
    @Test
    void a13ExpiredRefreshTokenReturns401() throws Exception {
        String email = "a13.expired@example.com";
        String phone = "+8801700000113";
        register(email, PASSWORD, phone, List.of("RIDER"));
        JsonNode login = loginJson(email, PASSWORD);
        UUID userId = UUID.fromString(login.get("userId").asText());

        RefreshToken expired = refreshTokenFactory.create(userId, null);
        jdbcTemplate.update("update refresh_tokens set expires_at = now() - interval '1 minute' " +
                        "where id = ?", expired.getId());

        mockMvc.perform(post("/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("refreshToken", expired.getRawToken()))))
                .andExpect(status().isUnauthorized());
    }

    // ---- A17: change password revokes all refresh families ----
    @Test
    void a17ChangePasswordRevokesAllRefreshFamilies() throws Exception {
        String email = "a17.change@example.com";
        String phone = "+8801700000117";
        register(email, PASSWORD, phone, List.of("RIDER"));
        JsonNode login = loginJson(email, PASSWORD);
        String refreshToken = login.get("refreshToken").asText();
        UUID userId = UUID.fromString(login.get("userId").asText());

        mockMvc.perform(post("/auth/change-password")
                        .header("X-User-Id", userId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentPassword", PASSWORD,
                                "newPassword", "N3w!StrongPass"))))
                .andExpect(status().isNoContent());

        // The old refresh token is now rejected.
        mockMvc.perform(post("/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("refreshToken", refreshToken))))
                .andExpect(status().isUnauthorized());
    }
}
