package com.pathayam.identity.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for JwtValidator: it must reject alg:none, a wrong issuer, a wrong
 * audience, a refresh tokenType, and a token expired beyond the 60 s skew, and accept
 * a token still within skew.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JwtValidatorTest {

    private JwtValidator validator;
    private String kid;
    private PrivateKey privateKey;
    private String publicPem;
    private UUID userId;
    private String jti;

    @BeforeAll
    void setUp() throws Exception {
        validator = new JwtValidator();
        kid = "2026-abcdef01";
        RSAKey rsaKey = new RSAKeyGenerator(2048).keyID(kid).generate();
        privateKey = rsaKey.toRSAPrivateKey();
        RSAPublicKey pub = rsaKey.toRSAPublicKey();
        publicPem = pem(pub.getEncoded(), true);
        userId = UUID.randomUUID();
        jti = UUID.randomUUID().toString();
    }

    private String sign(JWTClaimsSet claims) throws Exception {
        SignedJWT signed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(), claims);
        signed.sign(new RSASSASigner(privateKey));
        return signed.serialize();
    }

    private JWTClaimsSet claims(Date issue, Date expiry, String iss, String aud,
                                String tokenType) {
        return new JWTClaimsSet.Builder()
                .issuer(iss)
                .subject(userId.toString())
                .audience(aud)
                .issueTime(issue)
                .expirationTime(expiry)
                .jwtID(jti)
                .claim("tokenType", tokenType)
                .claim("roles", List.of("RIDER"))
                .build();
    }

    @Test
    void acceptsValidAccessToken() throws Exception {
        Date now = new Date();
        String token = sign(claims(now,
                new Date(now.getTime() + SecurityConstants.ACCESS_TTL_SECONDS * 1000),
                SecurityConstants.ISSUER, SecurityConstants.AUDIENCE,
                SecurityConstants.ACCESS_TOKEN_TYPE));
        assertThat(validator.validate(token, publicPem).getSubject()).isEqualTo(userId.toString());
    }

    @Test
    void rejectsAlgorithmNone() {
        PlainJWT plain = new PlainJWT(claims(new Date(),
                new Date(System.currentTimeMillis() + 900_000),
                SecurityConstants.ISSUER, SecurityConstants.AUDIENCE,
                SecurityConstants.ACCESS_TOKEN_TYPE));
        assertThatThrownBy(() -> validator.validate(plain.serialize(), publicPem))
                .isInstanceOf(JwtValidator.JwtValidationException.class);
    }

    @Test
    void rejectsWrongIssuer() throws Exception {
        Date now = new Date();
        String token = sign(claims(now,
                new Date(now.getTime() + 900_000), "evil-issuer",
                SecurityConstants.AUDIENCE, SecurityConstants.ACCESS_TOKEN_TYPE));
        assertThatThrownBy(() -> validator.validate(token, publicPem))
                .isInstanceOf(JwtValidator.JwtValidationException.class);
    }

    @Test
    void rejectsWrongAudience() throws Exception {
        Date now = new Date();
        String token = sign(claims(now,
                new Date(now.getTime() + 900_000), SecurityConstants.ISSUER,
                "evil-aud", SecurityConstants.ACCESS_TOKEN_TYPE));
        assertThatThrownBy(() -> validator.validate(token, publicPem))
                .isInstanceOf(JwtValidator.JwtValidationException.class);
    }

    @Test
    void rejectsRefreshTokenType() throws Exception {
        Date now = new Date();
        String token = sign(claims(now,
                new Date(now.getTime() + 900_000), SecurityConstants.ISSUER,
                SecurityConstants.AUDIENCE, SecurityConstants.REFRESH_TOKEN_TYPE));
        assertThatThrownBy(() -> validator.validate(token, publicPem))
                .isInstanceOf(JwtValidator.JwtValidationException.class);
    }

    @Test
    void acceptsTokenExpiredWithinSkew() throws Exception {
        Date now = new Date();
        Date exp = new Date(now.getTime() - 30_000); // 30 s in the past < 60 s skew
        String token = sign(claims(now, exp, SecurityConstants.ISSUER,
                SecurityConstants.AUDIENCE, SecurityConstants.ACCESS_TOKEN_TYPE));
        assertThat(validator.validate(token, publicPem)).isNotNull();
    }

    @Test
    void rejectsTokenExpiredBeyondSkew() throws Exception {
        Date now = new Date();
        Date exp = new Date(now.getTime() - 120_000); // 120 s in the past > 60 s skew
        String token = sign(claims(now, exp, SecurityConstants.ISSUER,
                SecurityConstants.AUDIENCE, SecurityConstants.ACCESS_TOKEN_TYPE));
        assertThatThrownBy(() -> validator.validate(token, publicPem))
                .isInstanceOf(JwtValidator.JwtValidationException.class);
    }

    private static String pem(byte[] der, boolean publicKey) {
        String type = publicKey ? "PUBLIC KEY" : "PRIVATE KEY";
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                + "\n-----END " + type + "-----";
    }
}
