package com.fcstreamtube.domain.entities;

import java.time.Instant;
import java.util.UUID;

public record UserToken(
        UUID id,
        UUID userId,
        String tokenValue,
        UserTokenType type,
        Instant expiresAt,
        Instant usedAt
) {

    public boolean isUsed() {
        return usedAt != null;
    }

    public boolean isExpired(Instant now) {
        return expiresAt.isBefore(now);
    }

    public boolean isValidFor(UserTokenType expectedType, Instant now) {
        return type == expectedType && !isUsed() && !isExpired(now);
    }

    public UserToken markUsed() {
        return new UserToken(id, userId, tokenValue, type, expiresAt, Instant.now());
    }
}
