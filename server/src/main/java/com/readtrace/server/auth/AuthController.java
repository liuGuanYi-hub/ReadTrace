package com.readtrace.server.auth;

import com.readtrace.server.auth.AuthDtos.AuthTokenResponse;
import com.readtrace.server.auth.AuthDtos.DeleteAccountResponse;
import com.readtrace.server.auth.AuthDtos.LogoutResponse;
import com.readtrace.server.auth.AuthDtos.PasswordLoginRequest;
import com.readtrace.server.auth.AuthDtos.PasswordRegisterRequest;
import com.readtrace.server.auth.AuthDtos.PasswordUpdatedResponse;
import com.readtrace.server.auth.AuthDtos.RefreshRequest;
import com.readtrace.server.auth.AuthDtos.RevokeSessionResponse;
import com.readtrace.server.auth.AuthDtos.SendOtpRequest;
import com.readtrace.server.auth.AuthDtos.SendOtpResponse;
import com.readtrace.server.auth.AuthDtos.SessionListResponse;
import com.readtrace.server.auth.AuthDtos.SetPasswordRequest;
import com.readtrace.server.auth.AuthDtos.UpdateProfileRequest;
import com.readtrace.server.auth.AuthDtos.UserInfo;
import com.readtrace.server.auth.AuthDtos.VerifyOtpRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final AvatarService avatarService;

    public AuthController(AuthService authService, AvatarService avatarService) {
        this.authService = authService;
        this.avatarService = avatarService;
    }

    @PostMapping("/otp/send")
    public SendOtpResponse sendOtp(
            HttpServletRequest httpRequest,
            @Valid @RequestBody SendOtpRequest request
    ) {
        return authService.sendOtp(request.email(), request.purpose(), clientIp(httpRequest));
    }

    @PostMapping("/otp/verify")
    public AuthTokenResponse verifyOtp(@Valid @RequestBody VerifyOtpRequest request) {
        return authService.verifyOtp(request.email(), request.code(), request.purpose(), request.deviceName());
    }

    @PostMapping("/register/password")
    public AuthTokenResponse registerWithPassword(
            HttpServletRequest httpRequest,
            @Valid @RequestBody PasswordRegisterRequest request
    ) {
        return authService.registerWithPassword(
                request.email(),
                request.password(),
                request.inviteCode(),
                request.nickname(),
                request.deviceName(),
                clientIp(httpRequest)
        );
    }

    @PostMapping("/login/password")
    public AuthTokenResponse loginWithPassword(
            HttpServletRequest httpRequest,
            @Valid @RequestBody PasswordLoginRequest request
    ) {
        return authService.loginWithPassword(
                request.email(),
                request.password(),
                request.deviceName(),
                clientIp(httpRequest)
        );
    }

    @PostMapping("/password/set")
    public PasswordUpdatedResponse setPassword(
            HttpServletRequest httpRequest,
            @Valid @RequestBody SetPasswordRequest request
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        authService.setPassword(ctx, request.currentPassword(), request.newPassword());
        return new PasswordUpdatedResponse(true);
    }

    @GetMapping("/me")
    public UserInfo me(HttpServletRequest httpRequest) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return authService.getProfile(ctx);
    }

    @PutMapping("/profile")
    public UserInfo updateProfile(
            HttpServletRequest httpRequest,
            @Valid @RequestBody UpdateProfileRequest request
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return authService.updateProfile(ctx, request.nickname(), request.avatarKey(), request.bio());
    }

    @PutMapping("/avatar")
    public UserInfo uploadAvatar(HttpServletRequest httpRequest) throws IOException {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        byte[] bytes = avatarService.readBounded(httpRequest.getInputStream());
        return avatarService.saveAvatar(ctx, bytes);
    }

    @GetMapping("/avatar")
    public ResponseEntity<byte[]> getAvatar(HttpServletRequest httpRequest) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        Optional<AvatarService.AvatarData> dataOpt = avatarService.getAvatar(ctx);
        if (dataOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        AvatarService.AvatarData data = dataOpt.get();
        String etag = "\"" + data.sha256() + "\"";
        String ifNoneMatch = httpRequest.getHeader(HttpHeaders.IF_NONE_MATCH);
        CacheControl cc = CacheControl.maxAge(300, TimeUnit.SECONDS).cachePrivate();
        if (ifNoneMatch != null && (ifNoneMatch.equals(etag) || ifNoneMatch.equals(data.sha256()))) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .cacheControl(cc)
                    .eTag(etag)
                    .header("X-Content-Type-Options", "nosniff")
                    .build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(data.contentType()))
                .contentLength(data.bytes().length)
                .cacheControl(cc)
                .eTag(etag)
                .header("X-Content-Type-Options", "nosniff")
                .body(data.bytes());
    }

    @DeleteMapping("/avatar")
    public UserInfo deleteAvatar(HttpServletRequest httpRequest) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return avatarService.deleteAvatar(ctx);
    }

    @GetMapping("/sessions")
    public SessionListResponse sessions(HttpServletRequest httpRequest) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return authService.listActiveSessions(ctx);
    }

    @DeleteMapping("/sessions/{sessionId}")
    public RevokeSessionResponse revokeSession(
            HttpServletRequest httpRequest,
            @PathVariable("sessionId") long sessionId
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        authService.revokeSession(ctx, sessionId);
        return new RevokeSessionResponse(true);
    }

    @PostMapping("/refresh")
    public AuthTokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return authService.refresh(request.refreshToken());
    }

    @PostMapping("/logout")
    public LogoutResponse logout(HttpServletRequest httpRequest) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        authService.logout(ctx);
        return new LogoutResponse(true);
    }

    @DeleteMapping("/account")
    public DeleteAccountResponse deleteAccount(HttpServletRequest httpRequest) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        authService.deleteAccount(ctx);
        return new DeleteAccountResponse(true);
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
