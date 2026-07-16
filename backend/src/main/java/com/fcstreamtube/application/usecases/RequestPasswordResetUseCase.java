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
public class RequestPasswordResetUseCase {

    private final UserRepository userRepository;
    private final UserTokenIssuer userTokenIssuer;
    private final EmailGateway emailGateway;
    private final String frontendUrl;

    public RequestPasswordResetUseCase(
            UserRepository userRepository,
            UserTokenIssuer userTokenIssuer,
            EmailGateway emailGateway,
            @Value("${app.frontend-url:http://localhost:4200}") String frontendUrl) {
        this.userRepository = userRepository;
        this.userTokenIssuer = userTokenIssuer;
        this.emailGateway = emailGateway;
        this.frontendUrl = frontendUrl;
    }

    @Transactional
    public void execute(String email) {
        userRepository.findByEmail(email).ifPresent(this::issuePasswordResetToken);
    }

    private void issuePasswordResetToken(User user) {
        UserToken token = userTokenIssuer.issue(user.id(), UserTokenType.PASSWORD_RESET);

        String resetUrl = frontendUrl + "/reset-password?token=" + token.tokenValue();
        emailGateway.sendPasswordResetEmail(user.email(), resetUrl);
    }
}
