package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.ports.out.EmailGateway;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.repositories.UserRepository;
import com.fcstreamtube.domain.repositories.UserTokenRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
public class ResendConfirmationUseCase {

    private final UserRepository userRepository;
    private final UserTokenRepository userTokenRepository;
    private final EmailGateway emailGateway;
    private final String baseUrl;

    public ResendConfirmationUseCase(
            UserRepository userRepository,
            UserTokenRepository userTokenRepository,
            EmailGateway emailGateway,
            @Value("${app.base-url:http://localhost:8080}") String baseUrl) {
        this.userRepository = userRepository;
        this.userTokenRepository = userTokenRepository;
        this.emailGateway = emailGateway;
        this.baseUrl = baseUrl;
    }

    @Transactional
    public void execute(String email) {
        userRepository.findByEmail(email)
                .filter(user -> !user.emailConfirmed())
                .ifPresent(this::issueNewConfirmationToken);
    }

    private void issueNewConfirmationToken(User user) {
        userTokenRepository.deleteByUserIdAndType(user.id(), UserTokenType.EMAIL_CONFIRMATION);

        String tokenValue = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(24, ChronoUnit.HOURS);
        userTokenRepository.save(new UserToken(
                null, user.id(), tokenValue, UserTokenType.EMAIL_CONFIRMATION, expiresAt, null));

        String confirmationUrl = baseUrl + "/api/auth/confirm?token=" + tokenValue;
        emailGateway.sendConfirmationEmail(user.email(), confirmationUrl);
    }
}
