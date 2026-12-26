package com.readtrace.server.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class AuthDtos {

    private AuthDtos() {}

    public record SendOtpRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @Size(max = 32) String purpose
    ) {}

    public record SendOtpResponse(
            boolean sent,
            long cooldownSeconds,
            long expiresInSeconds
    ) {}

    public record VerifyOtpRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Pattern(regexp = "^\\d{6}$", message = "验证码须为 6 位数字") String code,
            @Size(max = 32) String purpose,
            @Size(max = 128) String deviceName
    ) {}

    public record PasswordRegisterRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Size(min = 8, max = 128, message = "密码长度须在 8 到 128 位之间") String password,
            @NotBlank @Size(max = 64) String inviteCode,
            @Size(max = 64) String nickname,
            @Size(max = 128) String deviceName
    ) {}

    public record PasswordLoginRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Size(min = 1, max = 128) String password,
            @Size(max = 128) String deviceName
    ) {}

    public record SetPasswordRequest(
            @Size(max = 128) String currentPassword,
            @NotBlank @Size(min = 8, max = 128, message = "新密码长度须在 8 到 128 位之间") String newPassword
    ) {}

    public record UpdateProfileRequest(
            @Size(max = 64) String nickname,
            @Size(max = 64) String avatarKey,
            @Size(max = 280) String bio
    ) {}

    public record RefreshRequest(
            @NotBlank String refreshToken
    ) {}

    public record UserInfo(
            long id,
            String email,
            long createdAtEpochMs,
            String nickname,
            String avatarKey,
            String bio,
            boolean hasPassword,
            Long profileUpdatedAtEpochMs,
            Long avatarUpdatedAtEpochMs
    ) {}

    public record AuthTokenResponse(
            String accessToken,
            String refreshToken,
            long expiresInSeconds,
            long refreshExpiresInSeconds,
            UserInfo user
    ) {}

    public record SessionInfo(
            long id,
            String deviceName,
            long createdAtEpochMs,
            long expiresAtEpochMs,
            boolean current
    ) {}

    public record SessionListResponse(List<SessionInfo> sessions) {}

    public record RevokeSessionResponse(boolean revoked) {}

    public record PasswordUpdatedResponse(boolean updated) {}

    public record LogoutResponse(boolean loggedOut) {}

    public record DeleteAccountResponse(boolean deleted) {}
}
