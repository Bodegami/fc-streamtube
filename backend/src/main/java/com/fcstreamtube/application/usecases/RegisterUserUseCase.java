package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.ports.out.EmailGateway;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.exceptions.EmailAlreadyExistsException;
import com.fcstreamtube.domain.repositories.UserRepository;
import com.fcstreamtube.domain.repositories.UserTokenRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
public class RegisterUserUseCase {

    private final UserRepository userRepository;
    private final UserTokenRepository userTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailGateway emailGateway;
    private final String baseUrl;

    public RegisterUserUseCase(
            UserRepository userRepository,
            UserTokenRepository userTokenRepository,
            PasswordEncoder passwordEncoder,
            EmailGateway emailGateway,
            @Value("${app.base-url:http://localhost:8080}") String baseUrl) {
        this.userRepository = userRepository;
        this.userTokenRepository = userTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailGateway = emailGateway;
        this.baseUrl = baseUrl;
    }

    @Transactional
    public User execute(String name, String email, String rawPassword) {
        if (userRepository.existsByEmail(email)) {
            throw new EmailAlreadyExistsException("Email already registered: " + email);
        }

        String passwordHash = passwordEncoder.encode(rawPassword);
        User user = new User(null, name, email, passwordHash, false, null);
        User savedUser;
        try {
            savedUser = userRepository.save(user);
        } catch (DataIntegrityViolationException ex) {
            throw new EmailAlreadyExistsException("Email already registered: " + email, ex);
        }

        String tokenValue = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(24, ChronoUnit.HOURS);
        UserToken confirmationToken = new UserToken(
                null, savedUser.id(), tokenValue, UserTokenType.EMAIL_CONFIRMATION, expiresAt, null);
        userTokenRepository.save(confirmationToken);

        String confirmationUrl = baseUrl + "/api/auth/confirm?token=" + tokenValue;
        emailGateway.sendConfirmationEmail(savedUser.email(), confirmationUrl);

        return savedUser;
    }
}
