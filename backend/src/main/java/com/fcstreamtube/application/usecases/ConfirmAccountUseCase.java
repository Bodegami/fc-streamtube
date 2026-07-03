package com.fcstreamtube.application.usecases;

import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.exceptions.InvalidTokenException;
import com.fcstreamtube.domain.repositories.UserRepository;
import com.fcstreamtube.domain.repositories.UserTokenRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class ConfirmAccountUseCase {

    private final UserRepository userRepository;
    private final UserTokenRepository userTokenRepository;

    public ConfirmAccountUseCase(UserRepository userRepository, UserTokenRepository userTokenRepository) {
        this.userRepository = userRepository;
        this.userTokenRepository = userTokenRepository;
    }

    @Transactional
    public void execute(String tokenValue) {
        UserToken token = userTokenRepository.findByToken(tokenValue)
                .filter(t -> t.type() == UserTokenType.EMAIL_CONFIRMATION)
                .orElseThrow(() -> new InvalidTokenException("Confirmation token not found"));

        if (token.isUsed()) {
            throw new InvalidTokenException("Confirmation token already used");
        }
        if (token.isExpired(Instant.now())) {
            throw new InvalidTokenException("Confirmation token expired");
        }

        User user = userRepository.findById(token.userId())
                .orElseThrow(() -> new InvalidTokenException("User not found for confirmation token"));

        userRepository.save(new User(
                user.id(), user.name(), user.email(), user.passwordHash(), true, user.createdAt()));
        userTokenRepository.save(new UserToken(
                token.id(), token.userId(), token.tokenValue(), token.type(), token.expiresAt(), Instant.now()));
    }
}
