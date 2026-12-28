package com.marketplace.achat.adapter.in.web;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * LOCAL DEMO HELPER ONLY — disabled by default in production.
 * Issues HS256 JWT tokens matching the local JWT_SECRET so evaluators can test registered customer
 * and admin endpoints without deploying an external Client/Auth OAuth2 server.
 */
@RestController
@RequestMapping("/api/v1/dev/tokens")
@ConditionalOnProperty(name = "achat.security.dev-token-endpoint.enabled", havingValue = "true")
@Tag(name = "Dev Token Helper (Local Only)", description = "Issues local HS256 JWTs for demo/defence testing")
public class DevAuthTokenController {

    private final String jwtSecret;

    public DevAuthTokenController(@Value("${achat.security.jwt-secret}") String jwtSecret) {
        this.jwtSecret = jwtSecret;
    }

    public record DevTokenRequest(UUID customerId, List<String> roles) {}

    @PostMapping
    @Operation(summary = "Mint a local demo JWT (enabled only when achat.security.dev-token-endpoint.enabled=true)")
    public ResponseEntity<Map<String, Object>> mintToken(@RequestBody(required = false) DevTokenRequest request) throws Exception {
        UUID subject = (request != null && request.customerId() != null) ? request.customerId() : UUID.randomUUID();
        List<String> roles = (request != null && request.roles() != null && !request.roles().isEmpty())
                ? request.roles()
                : List.of("CUSTOMER");

        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(3600);

        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(subject.toString())
                .issuer("achat-local-dev-helper")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiresAt))
                .claim("roles", roles)
                .build();

        SignedJWT signedJWT = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        signedJWT.sign(new MACSigner(jwtSecret.getBytes(StandardCharsets.UTF_8)));

        return ResponseEntity.ok(Map.of(
                "customerId", subject.toString(),
                "roles", roles,
                "token", signedJWT.serialize(),
                "expiresAt", expiresAt.toString()
        ));
    }
}
