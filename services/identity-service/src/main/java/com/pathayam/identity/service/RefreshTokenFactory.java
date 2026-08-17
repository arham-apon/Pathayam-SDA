package com.pathayam.identity.service;

import com.pathayam.identity.domain.RefreshToken;
import com.pathayam.identity.security.SecurityConstants;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Creates refresh tokens and hashes them for storage. The raw token is returned to
 * the caller exactly once and never persisted.
 */
@Service
public class RefreshTokenFactory {

    private final SecureRandom secureRandom = new SecureRandom();

    public RefreshToken create(UUID userId, UUID familyId) {
        UUID id = UUID.randomUUID();
        String raw = generateRaw();
        String hash = sha256(raw);
        UUID fam = familyId != null ? familyId : UUID.randomUUID();
        RefreshToken token = new RefreshToken(id, userId, hash, fam,
                Instant.now(), Instant.now().plusSeconds(SecurityConstants.REFRESH_TTL_SECONDS));
        token.setRawToken(raw);
        return token;
    }

    private String generateRaw() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
