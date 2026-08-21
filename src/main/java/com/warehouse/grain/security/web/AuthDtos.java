package com.warehouse.grain.security.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Set;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank(message = "username is required") String username,
            @NotBlank(message = "password is required") String password) {
    }

    public record RefreshRequest(
            @NotBlank(message = "refreshToken is required") String refreshToken) {
    }

    public record TokenResponse(
            String accessToken,
            String refreshToken,
            String tokenType,
            long expiresInSeconds,
            UserProfile user) {
    }

    public record UserProfile(
            Long id,
            String username,
            String fullName,
            Set<String> roles) {
    }

    public record ChangePasswordRequest(
            @NotBlank(message = "currentPassword is required") String currentPassword,
            @NotBlank(message = "newPassword is required")
            @Size(min = 8, max = 72, message = "newPassword must be 8-72 characters") String newPassword) {
    }
}
