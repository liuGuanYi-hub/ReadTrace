package com.readtrace.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "readtrace.auth")
public record AuthProperties(
        long otpTtlSeconds,
        long otpCooldownSeconds,
        int otpDailyLimit,
        int otpMaxAttempts,
        long accessTokenTtlSeconds,
        long refreshTokenTtlSeconds,
        String mailMode,
        List<String> allowedOrigins
) {
    public AuthProperties {
        if (otpTtlSeconds <= 0) otpTtlSeconds = 300;
        if (otpCooldownSeconds <= 0) otpCooldownSeconds = 60;
        if (otpDailyLimit <= 0) otpDailyLimit = 10;
        if (otpMaxAttempts <= 0) otpMaxAttempts = 5;
        if (accessTokenTtlSeconds <= 0) accessTokenTtlSeconds = 604_800;
        if (refreshTokenTtlSeconds <= 0) refreshTokenTtlSeconds = 2_592_000;
        if (mailMode == null || mailMode.isBlank()) mailMode = "log-masked";
        if (allowedOrigins == null) allowedOrigins = List.of();
    }
}
