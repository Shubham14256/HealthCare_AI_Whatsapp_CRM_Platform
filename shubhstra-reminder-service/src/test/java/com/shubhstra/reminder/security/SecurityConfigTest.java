package com.shubhstra.reminder.security;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.OctetSequenceKey;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.SecurityContext;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.JwsAlgorithm;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityConfigTest {

    private static final String SECRET = "unit-test-secret-0123456789-abcdefgh";
    private static final String ISSUER = "https://test-project.supabase.co/auth/v1";

    private final AtomicReference<String> jwksPayload = new AtomicReference<>();
    private SecurityConfig securityConfig;
    private HttpServer jwksServer;
    private String jwksUri;
    private JwtEncoder hs256Encoder;

    @BeforeEach
    void setUp() throws IOException {
        securityConfig = new SecurityConfig();
        OctetSequenceKey hsKey = new OctetSequenceKey.Builder(SECRET.getBytes(StandardCharsets.UTF_8))
                .keyID("hs-test")
                .algorithm(JWSAlgorithm.HS256)
                .build();
        hs256Encoder = encoder(hsKey);

        jwksPayload.set(new JWKSet(List.of()).toString());
        jwksServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwksServer.createContext("/jwks", exchange -> {
            byte[] body = jwksPayload.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        jwksServer.start();
        jwksUri = "http://127.0.0.1:" + jwksServer.getAddress().getPort() + "/jwks";
    }

    @AfterEach
    void tearDown() {
        if (jwksServer != null) {
            jwksServer.stop(0);
        }
    }

    @Test
    void should_decodeJwt_when_legacyHs256ClaimsAreValid() {
        Jwt decoded = securityConfig.jwtDecoder("", SECRET, ISSUER)
                .decode(token(hs256Encoder, MacAlgorithm.HS256, ISSUER, "authenticated", 120, "hs-test"));

        assertThat(decoded.getClaimAsString("email")).isEqualTo("doctor@example.com");
    }

    @Test
    void should_decodeJwt_when_rs256JwksClaimsAreValid() throws Exception {
        RSAKey rsaKey = new RSAKeyGenerator(2048).keyID("rsa-test").generate();
        jwksPayload.set(new JWKSet(rsaKey.toPublicJWK()).toString());
        JwtEncoder rsaEncoder = encoder(rsaKey);

        Jwt decoded = securityConfig.jwtDecoder(jwksUri, "", ISSUER)
                .decode(token(rsaEncoder, SignatureAlgorithm.RS256, ISSUER, "authenticated", 120, "rsa-test"));

        assertThat(decoded.getClaimAsString("email")).isEqualTo("doctor@example.com");
    }

    @Test
    void should_decodeJwt_when_es256JwksClaimsAreValid() throws Exception {
        ECKey ecKey = new ECKeyGenerator(com.nimbusds.jose.jwk.Curve.P_256)
                .keyID("ec-test")
                .generate();
        jwksPayload.set(new JWKSet(ecKey.toPublicJWK()).toString());
        JwtEncoder ecEncoder = encoder(ecKey);

        Jwt decoded = securityConfig.jwtDecoder(jwksUri, "", ISSUER)
                .decode(token(ecEncoder, SignatureAlgorithm.ES256, ISSUER, "authenticated", 120, "ec-test"));

        assertThat(decoded.getClaimAsString("email")).isEqualTo("doctor@example.com");
    }

    @Test
    void should_rejectJwt_when_jwksModeReceivesHs256Token() throws Exception {
        RSAKey rsaKey = new RSAKeyGenerator(2048).keyID("rsa-test").generate();
        jwksPayload.set(new JWKSet(rsaKey.toPublicJWK()).toString());
        String hsToken = token(
                hs256Encoder, MacAlgorithm.HS256, ISSUER, "authenticated", 120, "hs-test");

        assertThatThrownBy(() -> securityConfig.jwtDecoder(jwksUri, SECRET, ISSUER).decode(hsToken))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void should_rejectJwt_when_hs256ModeReceivesRs256Token() throws Exception {
        RSAKey rsaKey = new RSAKeyGenerator(2048).keyID("rsa-test").generate();
        String rsToken = token(
                encoder(rsaKey), SignatureAlgorithm.RS256, ISSUER, "authenticated", 120, "rsa-test");

        assertThatThrownBy(() -> securityConfig.jwtDecoder("", SECRET, ISSUER).decode(rsToken))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void should_rejectJwt_when_audienceIsNotAuthenticated() {
        String jwt = token(hs256Encoder, MacAlgorithm.HS256, ISSUER, "other-audience", 120, "hs-test");

        assertThatThrownBy(() -> securityConfig.jwtDecoder("", SECRET, ISSUER).decode(jwt))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void should_rejectJwt_when_tokenHasExpired() {
        String jwt = token(hs256Encoder, MacAlgorithm.HS256, ISSUER, "authenticated", -120, "hs-test");

        assertThatThrownBy(() -> securityConfig.jwtDecoder("", SECRET, ISSUER).decode(jwt))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void should_rejectJwt_when_issuerDoesNotMatch() {
        String jwt = token(hs256Encoder, MacAlgorithm.HS256, ISSUER, "authenticated", 120, "hs-test");

        assertThatThrownBy(() -> securityConfig.jwtDecoder(
                "", SECRET, "https://other-project.supabase.co/auth/v1").decode(jwt))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void should_failConfiguration_when_noSigningConfigurationIsPresent() {
        assertThatThrownBy(() -> securityConfig.jwtDecoder("", "", ISSUER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SUPABASE_JWKS_URL");
    }

    private JwtEncoder encoder(com.nimbusds.jose.jwk.JWK jwk) {
        return new NimbusJwtEncoder(
                new ImmutableJWKSet<SecurityContext>(new JWKSet(jwk)));
    }

    private String token(
            JwtEncoder encoder,
            JwsAlgorithm algorithm,
            String issuer,
            String audience,
            long lifetimeSeconds,
            String keyId) {
        Instant now = Instant.now();
        Instant issuedAt = lifetimeSeconds < 0 ? now.minusSeconds(240) : now;
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .issuedAt(issuedAt)
                .expiresAt(now.plusSeconds(lifetimeSeconds))
                .audience(List.of(audience))
                .claim("sub", "123e4567-e89b-12d3-a456-426614174000")
                .claim("email", "doctor@example.com")
                .build();
        JwsHeader header = JwsHeader.with(algorithm).keyId(keyId).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
