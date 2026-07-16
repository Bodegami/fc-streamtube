package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.ports.out.EmailGateway;
import com.fcstreamtube.application.tokens.UserTokenIssuer;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.repositories.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResendConfirmationUseCase {

    private final UserRepository userRepository;
    private final UserTokenIssuer userTokenIssuer;
    private final EmailGateway emailGateway;
    private final String baseUrl;

    public ResendConfirmationUseCase(
            UserRepository userRepository,
            UserTokenIssuer userTokenIssuer,
            EmailGateway emailGateway,
            @Value("${app.base-url:http://localhost:8080}") String baseUrl) {
        this.userRepository = userRepository;
        this.userTokenIssuer = userTokenIssuer;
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
        UserToken token = userTokenIssuer.issue(user.id(), UserTokenType.EMAIL_CONFIRMATION);

        String confirmationUrl = baseUrl + "/api/auth/confirm?token=" + token.tokenValue();
        emailGateway.sendConfirmationEmail(user.email(), confirmationUrl);
    }
}
