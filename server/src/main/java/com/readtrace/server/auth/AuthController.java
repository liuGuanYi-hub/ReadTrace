package com.readtrace.server.auth;

import com.readtrace.server.auth.AuthDtos.AuthTokenResponse;
import com.readtrace.server.auth.AuthDtos.DeleteAccountResponse;
import com.readtrace.server.auth.AuthDtos.LogoutResponse;
import com.readtrace.server.auth.AuthDtos.RefreshRequest;
import com.readtrace.server.auth.AuthDtos.SendOtpRequest;
import com.readtrace.server.auth.AuthDtos.SendOtpResponse;
import com.readtrace.server.auth.AuthDtos.VerifyOtpRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/otp/send")
    public SendOtpResponse sendOtp(@Valid @RequestBody SendOtpRequest request) {
        return authService.sendOtp(request.email(), request.purpose());
    }

    @PostMapping("/otp/verify")
    public AuthTokenResponse verifyOtp(@Valid @RequestBody VerifyOtpRequest request) {
        return authService.verifyOtp(request.email(), request.code(), request.purpose(), request.deviceName());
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
}
