package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.ports.out.TokenIssuer;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.exceptions.InvalidCredentialsException;
import com.fcstreamtube.domain.repositories.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class LoginUseCase {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenIssuer tokenIssuer;

    public LoginUseCase(UserRepository userRepository, PasswordEncoder passwordEncoder, TokenIssuer tokenIssuer) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenIssuer = tokenIssuer;
    }

    public record Result(User user, String accessToken) {}

    public Result execute(String email, String rawPassword) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new InvalidCredentialsException("Invalid email or password"));

        if (!passwordEncoder.matches(rawPassword, user.passwordHash())) {
            throw new InvalidCredentialsException("Invalid email or password");
        }

        String accessToken = tokenIssuer.issueAccessToken(user.id(), user.email());
        return new Result(user, accessToken);
    }
}
