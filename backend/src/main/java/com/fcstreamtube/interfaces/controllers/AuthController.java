package com.fcstreamtube.interfaces.controllers;

import com.fcstreamtube.application.usecases.ConfirmAccountUseCase;
import com.fcstreamtube.application.usecases.GetCurrentUserUseCase;
import com.fcstreamtube.application.usecases.LoginUseCase;
import com.fcstreamtube.application.usecases.RegisterUserUseCase;
import com.fcstreamtube.application.usecases.RequestPasswordResetUseCase;
import com.fcstreamtube.application.usecases.ResendConfirmationUseCase;
import com.fcstreamtube.application.usecases.ResetPasswordUseCase;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.infrastructure.security.AuthCookieHelper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
public class AuthController {

    private final RegisterUserUseCase registerUserUseCase;
    private final ConfirmAccountUseCase confirmAccountUseCase;
    private final ResendConfirmationUseCase resendConfirmationUseCase;
    private final LoginUseCase loginUseCase;
    private final GetCurrentUserUseCase getCurrentUserUseCase;
    private final RequestPasswordResetUseCase requestPasswordResetUseCase;
    private final ResetPasswordUseCase resetPasswordUseCase;
    private final AuthCookieHelper authCookieHelper;

    public AuthController(
            RegisterUserUseCase registerUserUseCase,
            ConfirmAccountUseCase confirmAccountUseCase,
            ResendConfirmationUseCase resendConfirmationUseCase,
            LoginUseCase loginUseCase,
            GetCurrentUserUseCase getCurrentUserUseCase,
            RequestPasswordResetUseCase requestPasswordResetUseCase,
            ResetPasswordUseCase resetPasswordUseCase,
            AuthCookieHelper authCookieHelper) {
        this.registerUserUseCase = registerUserUseCase;
        this.confirmAccountUseCase = confirmAccountUseCase;
        this.resendConfirmationUseCase = resendConfirmationUseCase;
        this.loginUseCase = loginUseCase;
        this.getCurrentUserUseCase = getCurrentUserUseCase;
        this.requestPasswordResetUseCase = requestPasswordResetUseCase;
        this.resetPasswordUseCase = resetPasswordUseCase;
        this.authCookieHelper = authCookieHelper;
    }

    record RegisterRequest(
            @NotBlank @Size(min = 1, max = 255) String name,
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Size(min = 8, max = 128) String password
    ) {}

    record UserResponse(UUID id, String email, String name) {}

    record ResendConfirmationRequest(
            @NotBlank @Email @Size(max = 255) String email
    ) {}

    record LoginRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank String password
    ) {}

    record ForgotPasswordRequest(
            @NotBlank @Email @Size(max = 255) String email
    ) {}

    record ResetPasswordRequest(
            @NotBlank String token,
            @NotBlank @Size(min = 8, max = 128) String password
    ) {}

    @PostMapping("/api/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterRequest request) {
        User user = registerUserUseCase.execute(request.name(), request.email(), request.password());
        return new UserResponse(user.id(), user.email(), user.name());
    }

    @GetMapping("/api/auth/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirm(@RequestParam("token") @NotBlank String token) {
        confirmAccountUseCase.execute(token);
    }

    @PostMapping("/api/auth/resend-confirmation")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void resendConfirmation(@Valid @RequestBody ResendConfirmationRequest request) {
        resendConfirmationUseCase.execute(request.email());
    }

    @PostMapping("/api/auth/login")
    public ResponseEntity<UserResponse> login(@Valid @RequestBody LoginRequest request) {
        LoginUseCase.Result result = loginUseCase.execute(request.email(), request.password());
        User user = result.user();
        ResponseCookie cookie = authCookieHelper.buildSetCookie(result.accessToken());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(new UserResponse(user.id(), user.email(), user.name()));
    }

    @PostMapping("/api/auth/logout")
    public ResponseEntity<Void> logout() {
        ResponseCookie cookie = authCookieHelper.buildClearCookie();
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .build();
    }

    @GetMapping("/api/me")
    public UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        UUID userId = UUID.fromString(jwt.getSubject());
        User user = getCurrentUserUseCase.execute(userId);
        return new UserResponse(user.id(), user.email(), user.name());
    }

    @PostMapping("/api/auth/forgot-password")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        requestPasswordResetUseCase.execute(request.email());
    }

    @PostMapping("/api/auth/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        resetPasswordUseCase.execute(request.token(), request.password());
    }
}
