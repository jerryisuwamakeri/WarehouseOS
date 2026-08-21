package com.warehouse.grain.security.service;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@ConfigurationProperties(prefix = "app.security.jwt")
@Validated
@Getter
@Setter
public class JwtProperties {

    /**
     * HMAC signing key. Must be at least 32 bytes for HS256; supply a real secret through the
     * environment in every deployed environment.
     */
    @NotBlank
    private String secret;

    private String issuer = "grain-wms";

    private Duration accessTokenTtl = Duration.ofHours(8);

    private Duration refreshTokenTtl = Duration.ofDays(7);
}
