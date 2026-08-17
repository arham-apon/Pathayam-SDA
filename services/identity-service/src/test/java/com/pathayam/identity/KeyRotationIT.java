package com.pathayam.identity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.SignedJWT;
import com.pathayam.identity.domain.SigningKey;
import com.pathayam.identity.repository.SigningKeyRepository;
import com.pathayam.identity.security.JwtValidator;
import org.junit.jupiter.api.BeforeAll;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration test for signing-key rotation (spec §9.3, edge case A18): a token issued
 * before rotation must still validate afterwards, the JWKS must expose both keys, and
 * exactly one signing key may be active at the database level.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresInitializer.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KeyRotationIT {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    SigningKeyRepository signingKeyRepository;

    private final JwtValidator jwtValidator = new JwtValidator();

    private static final String EMAIL = "rotate@example.com";
    private static final String PASSWORD = "Str0ng!Passw0rd";
    private static final String ADMIN_ID = "00000000-0000-0000-0000-000000000001";

    private String accessTokenBeforeRotation;

    @BeforeAll
    void registerAndLogin() throws Exception {
        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", EMAIL,
                                "password", PASSWORD,
                                "fullName", "Rotate User",
                                "phone", "+8801700000221",
                                "roles", List.of("RIDER")))))
                .andExpect(status().isCreated());

        String login = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", EMAIL, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        accessTokenBeforeRotation = objectMapper.readTree(login).get("accessToken").asText();
    }

    @Test
    void rotationKeepsOldTokenValidAndJwksServesTwoKeys() throws Exception {
        String kidBefore = SignedJWT.parse(accessTokenBeforeRotation).getHeader().getKeyID();

        mockMvc.perform(post("/auth/keys/rotate").header("X-User-Id", ADMIN_ID))
                .andExpect(status().isOk());

        // JWKS now exposes both the active and the retired key.
        String jwks = mockMvc.perform(get("/auth/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        JsonNode keys = objectMapper.readTree(jwks).get("keys");
        assertThat(keys).hasSize(2);

        // Exactly one active signing key at the database level.
        List<SigningKey> active = signingKeyRepository.findByActiveTrue();
        assertThat(active).hasSize(1);
        assertThat(signingKeyRepository.countActive()).isEqualTo(1);

        // The old token still validates against the public key of the (retired) key that
        // signed it — retired keys stay in JWKS until their tokens expire.
        SigningKey oldKey = signingKeyRepository.findByKid(kidBefore).orElseThrow();
        assertThat(oldKey.isActive()).isFalse();
        assertThat(jwtValidator.validate(accessTokenBeforeRotation, oldKey.getPublicPem()))
                .isNotNull();
    }

    @Test
    void newLoginsAreSignedByTheActiveKey() throws Exception {
        mockMvc.perform(post("/auth/keys/rotate").header("X-User-Id", ADMIN_ID))
                .andExpect(status().isOk());
        SigningKey active = signingKeyRepository.findByActiveTrue().get(0);

        String login = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", EMAIL, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = objectMapper.readTree(login).get("accessToken").asText();
        assertThat(SignedJWT.parse(token).getHeader().getKeyID()).isEqualTo(active.getKid());
    }
}
