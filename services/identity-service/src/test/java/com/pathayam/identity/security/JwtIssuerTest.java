package com.pathayam.identity.security;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for JwtIssuer against the frozen access-token claim set (CONTRACTS.md §4.1).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JwtIssuerTest {

    private JwtIssuer issuer;
    private String kid;
    private String privatePem;
    private RSAPublicKey publicKey;
    private UUID userId;
    private String email;
    private List<String> roles;
    private String jti;

    @BeforeAll
    void setUp() throws Exception {
        issuer = new JwtIssuer();
        kid = "2026-abcdef01";
        RSAKey rsaKey = new RSAKeyGenerator(2048).keyID(kid).generate();
        PrivateKey privateKey = rsaKey.toRSAPrivateKey();
        privatePem = pem(privateKey.getEncoded(), false);
        publicKey = rsaKey.toRSAPublicKey();
        userId = UUID.randomUUID();
        email = "rider@example.com";
        roles = List.of("RIDER", "DRIVER");
        jti = UUID.randomUUID().toString();
    }

    @Test
    void claimSetMatchesContract() throws Exception {
        String token = issuer.issue(kid, privatePem, userId, email, roles, jti);
        JWTClaimsSet claims = SignedJWT.parse(token).getJWTClaimsSet();

        assertThat(claims.getIssuer()).isEqualTo("pathayam-identity");
        assertThat(claims.getSubject()).isEqualTo(userId.toString());
        assertThat(claims.getAudience()).containsExactly("pathayam");
        assertThat(claims.getJWTID()).isEqualTo(jti);
        assertThat(claims.getStringClaim("tokenType")).isEqualTo("access");
        assertThat(claims.getStringListClaim("roles")).containsExactly("RIDER", "DRIVER");
        assertThat(claims.getStringClaim("email")).isEqualTo(email);
    }

    @Test
    void headerCarriesKidAndRSA256() throws Exception {
        String token = issuer.issue(kid, privatePem, userId, email, roles, jti);
        SignedJWT signed = SignedJWT.parse(token);
        assertThat(signed.getHeader().getKeyID()).isEqualTo(kid);
        assertThat(signed.getHeader().getAlgorithm().getName()).isEqualTo("RS256");
    }

    @Test
    void accessTokenLivesExactly900Seconds() throws Exception {
        String token = issuer.issue(kid, privatePem, userId, email, roles, jti);
        SignedJWT signed = SignedJWT.parse(token);
        long iat = signed.getJWTClaimsSet().getIssueTime().getTime();
        long exp = signed.getJWTClaimsSet().getExpirationTime().getTime();
        assertThat(exp - iat).isEqualTo(900_000L);
    }

    @Test
    void signatureVerifiesAgainstPublicKey() throws Exception {
        String token = issuer.issue(kid, privatePem, userId, email, roles, jti);
        SignedJWT signed = SignedJWT.parse(token);
        assertThat(signed.verify(new RSASSAVerifier(publicKey))).isTrue();
    }

    private static String pem(byte[] der, boolean publicKey) {
        String type = publicKey ? "PUBLIC KEY" : "PRIVATE KEY";
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                + "\n-----END " + type + "-----";
    }
}
