package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.tokens.UserTokenValidator;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.exceptions.InvalidTokenException;
import com.fcstreamtube.domain.repositories.UserRepository;
import com.fcstreamtube.domain.repositories.UserTokenRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConfirmAccountUseCase {

    private final UserRepository userRepository;
    private final UserTokenRepository userTokenRepository;
    private final UserTokenValidator userTokenValidator;

    public ConfirmAccountUseCase(
            UserRepository userRepository,
            UserTokenRepository userTokenRepository,
            UserTokenValidator userTokenValidator) {
        this.userRepository = userRepository;
        this.userTokenRepository = userTokenRepository;
        this.userTokenValidator = userTokenValidator;
    }

    @Transactional
    public void execute(String tokenValue) {
        UserToken token = userTokenValidator.requireValid(tokenValue, UserTokenType.EMAIL_CONFIRMATION, "Confirmation");

        User user = userRepository.findById(token.userId())
                .orElseThrow(() -> new InvalidTokenException("User not found for confirmation token"));

        userRepository.save(user.withEmailConfirmed());
        userTokenRepository.save(token.markUsed());
    }
}
