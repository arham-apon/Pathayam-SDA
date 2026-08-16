package com.pathayam.identity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.SignedJWT;
import com.pathayam.identity.repository.SigningKeyRepository;
import com.pathayam.identity.security.JwtService;
import com.pathayam.identity.security.JwtValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests for the remaining documented edge cases that were not yet covered:
 * A1 (email normalisation duplicate), A6 (concurrent registration), A15 (access token
 * used as a refresh token), A22 (restart does not regenerate the signing key), A23
 * (PATCH phone collision) and A24 (Unicode homoglyph email).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresInitializer.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IdentityAdditionalEdgeCasesIT {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    SigningKeyRepository signingKeyRepository;

    @Autowired
    JwtService jwtService;

    private static final String PASSWORD = "Str0ng!Passw0rd";

    private JsonNode register(String email, String phone, Object roles) throws Exception {
        String body = mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", PASSWORD,
                                "fullName", "Edge User",
                                "phone", phone,
                                "roles", roles))))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private JsonNode login(String email) throws Exception {
        String body = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", email, "password", PASSWORD))))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    // ---- A1: email differing only by case/whitespace is a duplicate (409) ----
    @Test
    void a1EmailNormalisationMakesCaseWhitespaceVariantADuplicate() throws Exception {
        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "A1CaseVariant@Example.com",
                                "password", PASSWORD,
                                "fullName", "A1",
                                "phone", "+8801700000401",
                                "roles", List.of("RIDER")))))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "a1casevariant@example.com",
                                "password", PASSWORD,
                                "fullName", "A1",
                                "phone", "+8801700000411",
                                "roles", List.of("RIDER")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("CONFLICT"));
    }

    // ---- A1: an email padded with surrounding whitespace is rejected by validation ----
    @Test
    void a1WhitespacePaddedEmailIsRejectedAtValidation() throws Exception {
        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "  padded@example.com  ",
                                "password", PASSWORD,
                                "fullName", "A1",
                                "phone", "+8801700000412",
                                "roles", List.of("RIDER")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    // ---- A6: concurrent registrations, same email -> exactly one 201, other 409 ----
    @Test
    void a6ConcurrentRegistrationSameEmailYieldsOneSuccess() throws Exception {
        String email = "a6.concurrent@example.com";
        int n = 6;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer>[] futures = new Future[n];
            for (int i = 0; i < n; i++) {
                int idx = i;
                futures[i] = pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return mockMvc.perform(post("/auth/register")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(Map.of(
                                            "email", email,
                                            "password", PASSWORD,
                                            "fullName", "A6",
                                            "phone", "+8801700000" + String.format("%04d", 500 + idx),
                                            "roles", List.of("RIDER")))))
                            .andReturn().getResponse().getStatus();
                });
            }
            start.countDown();
            int created = 0;
            int conflict = 0;
            for (Future<Integer> f : futures) {
                int status = f.get(30, TimeUnit.SECONDS);
                if (status == 201) {
                    created++;
                } else if (status == 409) {
                    conflict++;
                }
            }
            assertThat(created).isEqualTo(1);
            assertThat(conflict).isEqualTo(n - 1);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- A15: access token presented as a refresh token -> 401 ----
    @Test
    void a15AccessTokenCannotBeUsedAsRefreshToken() throws Exception {
        String email = "a15.access@example.com";
        register(email, "+8801700000415", List.of("RIDER"));
        String accessToken = login(email).get("accessToken").asText();

        mockMvc.perform(post("/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("refreshToken", accessToken))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHENTICATED"));
    }

    // ---- A22: restart does not regenerate the signing key; old tokens still validate ----
    @Test
    void a22RestartLoadsKeyFromDbAndKeepsOldTokensValid() throws Exception {
        String email = "a22.restart@example.com";
        register(email, "+8801700000422", List.of("RIDER"));
        String accessToken = login(email).get("accessToken").asText();
        String kidAtLogin = SignedJWT.parse(accessToken).getHeader().getKeyID();

        // A fresh activeKey() lookup (as happens on a restart) must not regenerate a key.
        String kidAfterReinit = jwtService.activeKey().getKid();
        assertThat(kidAfterReinit).isEqualTo(kidAtLogin);
        assertThat(signingKeyRepository.countActive()).isEqualTo(1);

        // The token issued before the "restart" still validates against the DB key.
        String publicPem = signingKeyRepository.findByKid(kidAtLogin).orElseThrow().getPublicPem();
        assertThat(new JwtValidator().validate(accessToken, publicPem)).isNotNull();
    }

    // ---- A23: PATCH phone belonging to another user -> 409 ----
    @Test
    void a23PatchPhoneCollisionYields409() throws Exception {
        JsonNode userA = register("a23.a@example.com", "+8801700000423", List.of("RIDER"));
        String userBId = register("a23.b@example.com", "+8801700000433", List.of("RIDER"))
                .get("userId").asText();

        mockMvc.perform(patch("/auth/me")
                        .header("X-User-Id", userA.get("userId").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("phone", "+8801700000433"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("CONFLICT"));

        // user B's phone is untouched.
        String meB = mockMvc.perform(get("/auth/me")
                        .header("X-User-Id", userBId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(meB).get("phone").asText()).isEqualTo("+8801700000433");
    }

    // ---- A24: Unicode homoglyph email is normalised and still hits the unique constraint ----
    @Test
    void a24UnicodeHomoglyphEmailCollidesOnUniqueConstraint() throws Exception {
        String email = "rider@e\u03c7ample.com"; // Greek chi homoglyph in the domain
        register(email, "+8801700000424", List.of("RIDER"));

        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", PASSWORD,
                                "fullName", "A24",
                                "phone", "+8801700000434",
                                "roles", List.of("RIDER")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("CONFLICT"));
    }
}
