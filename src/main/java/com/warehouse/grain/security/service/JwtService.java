package com.warehouse.grain.security.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * Issues and validates the HS256 tokens used by the API.
 *
 * <p>Tokens are stateless and are not tracked server-side, so a token stays
 * valid until it expires. Shorten {@code accessTokenTtl} if that window
 * matters more than the extra round trips.
 */
@Service
@Slf4j
public class JwtService {

    private static final String CLAIM_TOKEN_TYPE = "typ";
    private static final String CLAIM_ROLES = "roles";
    private static final String CLAIM_FULL_NAME = "name";
    private static final String TYPE_ACCESS = "access";
    private static final String TYPE_REFRESH = "refresh";

    private final JwtProperties properties;
    private final SecretKey signingKey;

    public JwtService(JwtProperties properties) {
        this.properties = properties;
        byte[] keyBytes = properties.getSecret().getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 32) {
            throw new IllegalStateException(
                    "app.security.jwt.secret must be at least 32 bytes for HS256 (got "
                            + keyBytes.length + ")");
        }
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
    }

    public String issueAccessToken(AppUserPrincipal principal) {
        List<String> roles = principal.getRoles().stream().map(Enum::name).toList();
        return build(principal.getUsername(), TYPE_ACCESS, properties.getAccessTokenTtl(),
                builder -> builder
                        .claim(CLAIM_ROLES, roles)
                        .claim(CLAIM_FULL_NAME, principal.getFullName()));
    }

    public String issueRefreshToken(AppUserPrincipal principal) {
        return build(principal.getUsername(), TYPE_REFRESH, properties.getRefreshTokenTtl(), builder -> builder);
    }

    public Duration accessTokenTtl() {
        return properties.getAccessTokenTtl();
    }

    /** Returns the subject of a valid access token, or empty if the token is unusable. */
    public Optional<String> resolveAccessSubject(String token) {
        return parse(token).filter(claims -> TYPE_ACCESS.equals(claims.get(CLAIM_TOKEN_TYPE, String.class)))
                .map(Claims::getSubject);
    }

    /** Returns the subject of a valid refresh token, or empty if the token is unusable. */
    public Optional<String> resolveRefreshSubject(String token) {
        return parse(token).filter(claims -> TYPE_REFRESH.equals(claims.get(CLAIM_TOKEN_TYPE, String.class)))
                .map(Claims::getSubject);
    }

    private Optional<Claims> parse(String token) {
        try {
            return Optional.of(Jwts.parser()
                    .verifyWith(signingKey)
                    .requireIssuer(properties.getIssuer())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload());
        } catch (JwtException | IllegalArgumentException ex) {
            log.debug("Rejected JWT: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private String build(String subject, String tokenType, Duration ttl,
                         java.util.function.UnaryOperator<io.jsonwebtoken.JwtBuilder> customiser) {
        Instant now = Instant.now();
        io.jsonwebtoken.JwtBuilder builder = Jwts.builder()
                .issuer(properties.getIssuer())
                .subject(subject)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .claim(CLAIM_TOKEN_TYPE, tokenType);
        return customiser.apply(builder).signWith(signingKey).compact();
    }
}
