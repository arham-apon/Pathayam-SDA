package com.pathayam.identity.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.pathayam.identity.domain.SigningKey;
import com.pathayam.identity.repository.SigningKeyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Owns the RS256 signing keys. On first startup (empty signing_keys table) a key
 * is generated and persisted; it is NOT regenerated on every boot so restarts do
 * not invalidate previously issued tokens.
 */
@Service
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);

    private final SigningKeyRepository signingKeyRepository;
    private final JwtIssuer jwtIssuer;

    @Autowired
    public JwtService(SigningKeyRepository signingKeyRepository) {
        this(signingKeyRepository, new JwtIssuer());
    }

    JwtService(SigningKeyRepository signingKeyRepository, JwtIssuer jwtIssuer) {
        this.signingKeyRepository = signingKeyRepository;
        this.jwtIssuer = jwtIssuer;
    }

    @Transactional
    public SigningKey activeKey() {
        ensureKeyExists();
        List<SigningKey> active = signingKeyRepository.findByActiveTrue();
        return active.get(0);
    }

    @Transactional
    protected void ensureKeyExists() {
        if (signingKeyRepository.countActive() == 0) {
            generateKey();
        }
    }

    @Transactional
    public String rotateKey() {
        List<SigningKey> current = signingKeyRepository.findActiveForUpdate();
        // Retire the existing active key(s) before inserting the new one. The partial
        // unique index uq_signing_keys_one_active permits exactly one active row, so the
        // new key must not be inserted while an old one is still active.
        for (SigningKey old : current) {
            old.retire();
            signingKeyRepository.save(old);
        }
        signingKeyRepository.flush();
        SigningKey newKey = generateKey();
        return newKey.getKid();
    }

    private SigningKey generateKey() {
        try {
            RSAKey rsaKey = new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString())
                    .generate();
            String kid = "2026-" + rsaKey.getKeyID().substring(0, 8);
            SigningKey key = new SigningKey(kid,
                    pem(rsaKey.toPublicKey().getEncoded(), true),
                    pem(rsaKey.toPrivateKey().getEncoded(), false),
                    "RS256");
            return signingKeyRepository.save(key);
        } catch (JOSEException e) {
            throw new IllegalStateException("failed to generate RSA key", e);
        }
    }

    private static String pem(byte[] der, boolean publicKey) {
        String type = publicKey ? "PUBLIC KEY" : "PRIVATE KEY";
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                + "\n-----END " + type + "-----";
    }

    @Transactional
    public String issueAccessToken(UUID userId, String email, List<String> roles, String jti) {
        SigningKey key = activeKey();
        return jwtIssuer.issue(key.getKid(), key.getPrivatePem(), userId, email, roles, jti);
    }

    public static PublicKey parsePublicKey(String pem) {
        try {
            String base64 = pem.replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s", "");
            byte[] der = Base64.getDecoder().decode(base64);
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (Exception e) {
            throw new IllegalStateException("failed to parse public key", e);
        }
    }

    @Transactional
    public String jwksJson() {
        List<SigningKey> keys = signingKeyRepository.findAll();
        List<com.nimbusds.jose.jwk.JWK> jwks = new java.util.ArrayList<>();
        for (SigningKey key : keys) {
            PublicKey pub = parsePublicKey(key.getPublicPem());
            RSAKey rsaKey = new RSAKey.Builder((RSAPublicKey) pub)
                    .keyID(key.getKid())
                    .algorithm(JWSAlgorithm.RS256)
                    .keyUse(com.nimbusds.jose.jwk.KeyUse.SIGNATURE)
                    .build();
            jwks.add(rsaKey.toPublicJWK());
        }
        return new JWKSet(jwks).toPublicJWKSet().toString();
    }
}
