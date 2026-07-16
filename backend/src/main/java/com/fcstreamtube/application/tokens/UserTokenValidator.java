package com.fcstreamtube.application.tokens;

import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.exceptions.InvalidTokenException;
import com.fcstreamtube.domain.repositories.UserTokenRepository;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class UserTokenValidator {

    private final UserTokenRepository userTokenRepository;

    public UserTokenValidator(UserTokenRepository userTokenRepository) {
        this.userTokenRepository = userTokenRepository;
    }

    public UserToken requireValid(String tokenValue, UserTokenType type, String tokenLabel) {
        UserToken token = userTokenRepository.findByToken(tokenValue)
                .filter(t -> t.type() == type)
                .orElseThrow(() -> new InvalidTokenException(tokenLabel + " token not found"));

        Instant now = Instant.now();
        if (token.isValidFor(type, now)) {
            return token;
        }
        if (token.isUsed()) {
            throw new InvalidTokenException(tokenLabel + " token already used");
        }
        throw new InvalidTokenException(tokenLabel + " token expired");
    }
}
