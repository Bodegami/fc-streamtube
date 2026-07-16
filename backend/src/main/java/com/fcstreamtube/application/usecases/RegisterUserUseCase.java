package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.ports.out.EmailGateway;
import com.fcstreamtube.application.tokens.UserTokenIssuer;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.exceptions.EmailAlreadyExistsException;
import com.fcstreamtube.domain.repositories.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegisterUserUseCase {

    private final UserRepository userRepository;
    private final UserTokenIssuer userTokenIssuer;
    private final PasswordEncoder passwordEncoder;
    private final EmailGateway emailGateway;
    private final String baseUrl;

    public RegisterUserUseCase(
            UserRepository userRepository,
            UserTokenIssuer userTokenIssuer,
            PasswordEncoder passwordEncoder,
            EmailGateway emailGateway,
            @Value("${app.base-url:http://localhost:8080}") String baseUrl) {
        this.userRepository = userRepository;
        this.userTokenIssuer = userTokenIssuer;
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

        UserToken confirmationToken = userTokenIssuer.issue(savedUser.id(), UserTokenType.EMAIL_CONFIRMATION);
        String confirmationUrl = baseUrl + "/api/auth/confirm?token=" + confirmationToken.tokenValue();
        emailGateway.sendConfirmationEmail(savedUser.email(), confirmationUrl);

        return savedUser;
    }
}
