package com.pathayam.identity.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Builds and signs RS256 access tokens exactly as the frozen contract specifies
 * (CONTRACTS.md §4.1). Kept free of Spring so it can be unit tested in isolation.
 */
public final class JwtIssuer {

    public String issue(String kid, String privatePem, UUID userId, String email,
                        List<String> roles, String jti) {
        try {
            PrivateKey privateKey = parsePrivateKey(privatePem);
            Date now = new Date();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(SecurityConstants.ISSUER)
                    .subject(userId.toString())
                    .audience(SecurityConstants.AUDIENCE)
                    .issueTime(now)
                    .expirationTime(new Date(now.getTime() + SecurityConstants.ACCESS_TTL_SECONDS * 1000))
                    .jwtID(jti)
                    .claim("tokenType", SecurityConstants.ACCESS_TOKEN_TYPE)
                    .claim("roles", roles)
                    .claim("email", email)
                    .build();
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build();
            SignedJWT signed = new SignedJWT(header, claims);
            signed.sign(new RSASSASigner(privateKey));
            return signed.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("failed to sign JWT", e);
        }
    }

    static PrivateKey parsePrivateKey(String pem) {
        try {
            String base64 = pem.replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s", "");
            byte[] der = Base64.getDecoder().decode(base64);
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception e) {
            throw new IllegalStateException("failed to parse private key", e);
        }
    }
}
