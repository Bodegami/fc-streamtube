package com.fcstreamtube.interfaces.controllers;

import com.fcstreamtube.application.usecases.ConfirmAccountUseCase;
import com.fcstreamtube.application.usecases.RegisterUserUseCase;
import com.fcstreamtube.application.usecases.ResendConfirmationUseCase;
import com.fcstreamtube.domain.entities.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final RegisterUserUseCase registerUserUseCase;
    private final ConfirmAccountUseCase confirmAccountUseCase;
    private final ResendConfirmationUseCase resendConfirmationUseCase;

    public AuthController(
            RegisterUserUseCase registerUserUseCase,
            ConfirmAccountUseCase confirmAccountUseCase,
            ResendConfirmationUseCase resendConfirmationUseCase) {
        this.registerUserUseCase = registerUserUseCase;
        this.confirmAccountUseCase = confirmAccountUseCase;
        this.resendConfirmationUseCase = resendConfirmationUseCase;
    }

    record RegisterRequest(
            @NotBlank @Size(min = 1, max = 255) String name,
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Size(min = 8, max = 128) String password
    ) {}

    record RegisterResponse(UUID id, String email, String name) {}

    record ResendConfirmationRequest(
            @NotBlank @Email @Size(max = 255) String email
    ) {}

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(@Valid @RequestBody RegisterRequest request) {
        User user = registerUserUseCase.execute(request.name(), request.email(), request.password());
        return new RegisterResponse(user.id(), user.email(), user.name());
    }

    @GetMapping("/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirm(@RequestParam("token") @NotBlank String token) {
        confirmAccountUseCase.execute(token);
    }

    @PostMapping("/resend-confirmation")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void resendConfirmation(@Valid @RequestBody ResendConfirmationRequest request) {
        resendConfirmationUseCase.execute(request.email());
    }
}
