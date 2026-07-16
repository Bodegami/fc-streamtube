package com.fcstreamtube.application.tokens;

import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.repositories.UserTokenRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Component
public class UserTokenIssuer {

    private final UserTokenRepository userTokenRepository;
    private final long ttlHours;

    public UserTokenIssuer(
            UserTokenRepository userTokenRepository,
            @Value("${app.token.ttl-hours:24}") long ttlHours) {
        this.userTokenRepository = userTokenRepository;
        this.ttlHours = ttlHours;
    }

    public UserToken issue(UUID userId, UserTokenType type) {
        userTokenRepository.deleteByUserIdAndType(userId, type);

        String tokenValue = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(ttlHours, ChronoUnit.HOURS);
        return userTokenRepository.save(new UserToken(null, userId, tokenValue, type, expiresAt, null));
    }
}
