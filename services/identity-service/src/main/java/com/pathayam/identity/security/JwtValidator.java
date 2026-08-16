package com.pathayam.identity.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.text.ParseException;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;

/**
 * Validates RS256 access tokens against a public key, enforcing the frozen contract
 * (CONTRACTS.md §4.1): the algorithm must be RS256 (never one the token itself
 * declares), the issuer and audience must match, the tokenType must be "access",
 * and the token must not be expired beyond the 60 s clock skew. Throws
 * {@link JwtValidationException} with a reason when validation fails.
 */
public final class JwtValidator {

    public JWTClaimsSet validate(String token, String publicPem) {
        try {
            SignedJWT signed = SignedJWT.parse(token);
            JWSHeader header = signed.getHeader();
            if (!JWSAlgorithm.RS256.equals(header.getAlgorithm())) {
                throw new JwtValidationException("unsupported algorithm " + header.getAlgorithm());
            }
            RSAPublicKey publicKey = parsePublicKey(publicPem);
            if (!signed.verify(new RSASSAVerifier(publicKey))) {
                throw new JwtValidationException("invalid signature");
            }
            JWTClaimsSet claims = signed.getJWTClaimsSet();
            if (!SecurityConstants.ISSUER.equals(claims.getIssuer())) {
                throw new JwtValidationException("unexpected issuer");
            }
            List<String> audience = claims.getAudience();
            if (audience == null || !audience.contains(SecurityConstants.AUDIENCE)) {
                throw new JwtValidationException("unexpected audience");
            }
            if (!SecurityConstants.ACCESS_TOKEN_TYPE.equals(claims.getStringClaim("tokenType"))) {
                throw new JwtValidationException("unexpected token type");
            }
            Instant now = Instant.now();
            Date exp = claims.getExpirationTime();
            if (exp != null
                    && exp.toInstant().isBefore(now.minusSeconds(SecurityConstants.CLOCK_SKEW_SECONDS))) {
                throw new JwtValidationException("token expired");
            }
            return claims;
        } catch (ParseException e) {
            throw new JwtValidationException("malformed token");
        } catch (JOSEException e) {
            throw new JwtValidationException("signature verification failed", e);
        }
    }

    public static RSAPublicKey parsePublicKey(String pem) {
        try {
            String base64 = pem.replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s", "");
            byte[] der = Base64.getDecoder().decode(base64);
            return (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(der));
        } catch (Exception e) {
            throw new IllegalStateException("failed to parse public key", e);
        }
    }

    public static class JwtValidationException extends RuntimeException {
        public JwtValidationException(String message) {
            super(message);
        }

        public JwtValidationException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
