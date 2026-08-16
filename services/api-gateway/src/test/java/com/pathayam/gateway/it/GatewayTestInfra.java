package com.pathayam.gateway.it;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import reactor.core.publisher.Flux;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

/**
 * Shared backend infrastructure for the gateway integration tests: a WireMock
 * HTTP backend (route targets + JWKS), a streaming SSE server and a WebSocket
 * echo server. Also owns the test RSA key pair and the helpers that sign the
 * JWTs the gateway validates against.
 */
public final class GatewayTestInfra {

    public static final int WIREMOCK_PORT = 18080;
    public static final int SSE_PORT = 18081;
    public static final int WS_PORT = 18082;

    public static final WireMockServer WIREMOCK = new WireMockServer(
            WireMockConfiguration.options().port(WIREMOCK_PORT));

    private static DisposableServer sseServer;
    private static DisposableServer wsServer;

    private static final RSAKey TEST_KEY = generateKey();

    private static boolean started;

    private GatewayTestInfra() {
    }

    public static synchronized void start() {
        if (started) {
            return;
        }
        if (!WIREMOCK.isRunning()) {
            WIREMOCK.start();
        }
        if (sseServer == null) {
            sseServer = HttpServer.create()
                    .port(SSE_PORT)
                    .route(routes -> routes.get("/assistant/chat/stream", (req, res) -> {
                        res.header("Content-Type", "text/event-stream");
                        res.header("Cache-Control", "no-cache");
                        return res.sendString(Flux.interval(Duration.ofMillis(250)).take(4)
                                .map(i -> "data: chunk-" + i + "\n\n"));
                    }))
                    .bindNow();
            wsServer = HttpServer.create()
                    .port(WS_PORT)
                    .route(routes -> routes.ws("/ws/driver-location", (in, out) -> out.send(in.receive().retain())))
                    .bindNow();
        }
        Runtime.getRuntime().addShutdownHook(new Thread(GatewayTestInfra::stop));
        started = true;
    }

    public static synchronized void stop() {
        if (sseServer != null) {
            sseServer.disposeNow();
            sseServer = null;
        }
        if (wsServer != null) {
            wsServer.disposeNow();
            wsServer = null;
        }
        if (WIREMOCK.isRunning()) {
            WIREMOCK.stop();
        }
        started = false;
    }

    public static void stubJwks() {
        WIREMOCK.stubFor(get(urlEqualTo("/auth/.well-known/jwks.json"))
                .willReturn(okJson(new JWKSet(TEST_KEY).toString())));
    }

    /** Issues a valid RS256 access token for the given user and roles. */
    public static String tokenFor(String userId, List<String> roles) {
        try {
            Instant now = Instant.now();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer("pathayam-identity")
                    .audience("pathayam")
                    .subject(userId)
                    .issueTime(Date.from(now))
                    .expirationTime(Date.from(now.plusSeconds(900)))
                    .jwtID(UUID.randomUUID().toString())
                    .claim("tokenType", "access")
                    .claim("email", "rider@example.com")
                    .claim("roles", roles)
                    .build();
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(TEST_KEY.getKeyID())
                    .type(JOSEObjectType.JWT)
                    .build();
            SignedJWT jwt = new SignedJWT(header, claims);
            jwt.sign(new RSASSASigner(TEST_KEY.toPrivateKey()));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException("failed to sign test token", e);
        }
    }

    private static RSAKey generateKey() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            return new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                    .privateKey(pair.getPrivate())
                    .keyID("test-kid")
                    .algorithm(JWSAlgorithm.RS256)
                    .build();
        } catch (Exception e) {
            throw new IllegalStateException("failed to generate test RSA key", e);
        }
    }
}