package com.pathayam.identity.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.identity.security.CurrentUser;
import com.pathayam.identity.security.JwtService;
import com.pathayam.identity.service.AuthService;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.OptimisticLockException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * @WebMvcTest slice test for AuthController with a mocked AuthService: asserts the
 * documented status codes and the frozen error-envelope shape for every documented
 * failure (spec §9.2, CONTRACTS.md §5).
 */
@WebMvcTest(AuthController.class)
@AutoConfigureMockMvc(addFilters = false)
class AuthControllerWebMvcTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @MockBean
    AuthService authService;

    @MockBean
    JwtService jwtService;

    @MockBean
    CurrentUser currentUser;

    private static final String CID = "0f1a2b3c-4d5e-6f70-8192-a3b4c5d6e7f8";
    private static final String USER_ID = "11111111-1111-1111-1111-111111111111";

    private String body(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private org.springframework.test.web.servlet.ResultActions expectEnvelope(
            org.springframework.test.web.servlet.ResultActions result,
            int status, String code) throws Exception {
        result.andExpect(status().is(status))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.error").value(code))
                .andExpect(jsonPath("$.path").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.correlationId").value(CID));
        return result;
    }

    // ---- register: validation failure -> 400 VALIDATION_ERROR (bean validation) ----
    @Test
    void registerValidationFailureYields400Envelope() throws Exception {
        Map<String, Object> bad = Map.of(
                "email", "not-an-email",
                "password", "weak",
                "fullName", "X",
                "phone", "bad",
                "roles", List.of());
        expectEnvelope(mockMvc.perform(post("/auth/register")
                        .header("X-Correlation-Id", CID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bad))),
                400, "VALIDATION_ERROR");
    }

    // ---- register: duplicate -> 409 CONFLICT ----
    @Test
    void registerDuplicateYields409Envelope() throws Exception {
        when(authService.register(any()))
                .thenThrow(new AuthService.DuplicateAccountException());
        expectEnvelope(mockMvc.perform(post("/auth/register")
                        .header("X-Correlation-Id", CID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(validRegister()))),
                409, "CONFLICT");
    }

    // ---- register: ADMIN self-assignment -> 403 FORBIDDEN ----
    @Test
    void registerAdminSelfAssignmentYields403Envelope() throws Exception {
        when(authService.register(any()))
                .thenThrow(new AuthService.AdminSelfAssignmentException());
        expectEnvelope(mockMvc.perform(post("/auth/register")
                        .header("X-Correlation-Id", CID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(validRegister()))),
                403, "FORBIDDEN");
    }

    // ---- login: wrong password -> 401 UNAUTHENTICATED generic message ----
    @Test
    void loginBadCredentialsYields401Envelope() throws Exception {
        when(authService.login(anyString(), anyString()))
                .thenThrow(new AuthService.BadCredentialsException());
        expectEnvelope(mockMvc.perform(post("/auth/login")
                        .header("X-Correlation-Id", CID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("email", "r@example.com", "password", "Wrong!Pass1")))),
                401, "UNAUTHENTICATED")
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    // ---- login: locked account -> 401 with the locked message ----
    @Test
    void loginLockedYields401Envelope() throws Exception {
        when(authService.login(anyString(), anyString()))
                .thenThrow(new AuthService.AccountLockedException());
        expectEnvelope(mockMvc.perform(post("/auth/login")
                        .header("X-Correlation-Id", CID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("email", "r@example.com", "password", "Wrong!Pass1")))),
                401, "UNAUTHENTICATED")
                .andExpect(jsonPath("$.message").value("Account temporarily locked"));
    }

    // ---- refresh: invalid token -> 401 UNAUTHENTICATED ----
    @Test
    void refreshInvalidYields401Envelope() throws Exception {
        when(authService.refresh(anyString()))
                .thenThrow(new AuthService.AuthException("Invalid refresh token"));
        expectEnvelope(mockMvc.perform(post("/auth/refresh")
                        .header("X-Correlation-Id", CID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("refreshToken", "bogus")))),
                401, "UNAUTHENTICATED");
    }

    // ---- me: missing user -> 404 NOT_FOUND (EntityNotFoundException) ----
    @Test
    void meMissingUserYields404Envelope() throws Exception {
        when(authService.me(any())).thenThrow(new EntityNotFoundException());
        expectEnvelope(mockMvc.perform(get("/auth/me")
                        .header("X-User-Id", USER_ID)
                        .header("X-Correlation-Id", CID)),
                404, "NOT_FOUND");
    }

    // ---- PATCH me: phone collision -> 409 CONFLICT ----
    @Test
    void updateProfilePhoneCollisionYields409Envelope() throws Exception {
        doThrow(new AuthService.DuplicateAccountException())
                .when(authService).updateProfile(any(), any());
        expectEnvelope(mockMvc.perform(patch("/auth/me")
                        .header("X-User-Id", USER_ID)
                        .header("X-Correlation-Id", CID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("phone", "+8801711111111")))),
                409, "CONFLICT");
    }

    // ---- change-password: bad current password -> 401 ----
    @Test
    void changePasswordBadCurrentYields401Envelope() throws Exception {
        doThrow(new AuthService.BadCredentialsException())
                .when(authService).changePassword(any(), anyString(), anyString());
        expectEnvelope(mockMvc.perform(post("/auth/change-password")
                        .header("X-User-Id", USER_ID)
                        .header("X-Correlation-Id", CID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("currentPassword", "Wrong!Pass1",
                                "newPassword", "N3w!StrongPass")))),
                401, "UNAUTHENTICATED");
    }

    // ---- optimistic lock -> 409 CONFLICT ----
    @Test
    void optimisticLockYields409Envelope() throws Exception {
        when(authService.me(any())).thenThrow(new OptimisticLockException());
        expectEnvelope(mockMvc.perform(get("/auth/me")
                        .header("X-User-Id", USER_ID)
                        .header("X-Correlation-Id", CID)),
                409, "CONFLICT");
    }

    // ---- unexpected error -> 500 INTERNAL_ERROR with generic message ----
    @Test
    void unexpectedErrorYields500Envelope() throws Exception {
        when(authService.me(any())).thenThrow(new IllegalStateException("boom"));
        expectEnvelope(mockMvc.perform(get("/auth/me")
                        .header("X-User-Id", USER_ID)
                        .header("X-Correlation-Id", CID)),
                500, "INTERNAL_ERROR")
                .andExpect(jsonPath("$.message").value("An unexpected error occurred"));
    }

    private Map<String, Object> validRegister() {
        return Map.of(
                "email", "rider@example.com",
                "password", "Str0ng!Passw0rd",
                "fullName", "Rahim Uddin",
                "phone", "+8801711223344",
                "roles", List.of("RIDER"));
    }
}
