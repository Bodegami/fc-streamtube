package com.fcstreamtube.domain.entities;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class UserTokenTest {

    private static final Instant NOW = Instant.parse("2026-07-02T12:00:00Z");

    private UserToken tokenWith(UserTokenType type, Instant expiresAt, Instant usedAt) {
        return new UserToken(UUID.randomUUID(), UUID.randomUUID(), "opaque-token", type, expiresAt, usedAt);
    }

    @Test
    void givenMatchingTypeUnusedAndUnexpired_whenIsValidFor_thenReturnsTrue() {
        UserToken token = tokenWith(UserTokenType.EMAIL_CONFIRMATION, NOW.plus(1, ChronoUnit.HOURS), null);

        assertThat(token.isValidFor(UserTokenType.EMAIL_CONFIRMATION, NOW)).isTrue();
    }

    @Test
    void givenDifferentType_whenIsValidFor_thenReturnsFalse() {
        UserToken token = tokenWith(UserTokenType.PASSWORD_RESET, NOW.plus(1, ChronoUnit.HOURS), null);

        assertThat(token.isValidFor(UserTokenType.EMAIL_CONFIRMATION, NOW)).isFalse();
    }

    @Test
    void givenUsedToken_whenIsUsed_thenReturnsTrueAndTokenIsInvalid() {
        UserToken token = tokenWith(UserTokenType.EMAIL_CONFIRMATION,
                NOW.plus(1, ChronoUnit.HOURS), NOW.minus(5, ChronoUnit.MINUTES));

        assertThat(token.isUsed()).isTrue();
        assertThat(token.isValidFor(UserTokenType.EMAIL_CONFIRMATION, NOW)).isFalse();
    }

    @Test
    void givenUnusedToken_whenIsUsed_thenReturnsFalse() {
        UserToken token = tokenWith(UserTokenType.EMAIL_CONFIRMATION, NOW.plus(1, ChronoUnit.HOURS), null);

        assertThat(token.isUsed()).isFalse();
    }

    @Test
    void givenExpiredToken_whenIsExpired_thenReturnsTrueAndTokenIsInvalid() {
        UserToken token = tokenWith(UserTokenType.EMAIL_CONFIRMATION, NOW.minus(1, ChronoUnit.HOURS), null);

        assertThat(token.isExpired(NOW)).isTrue();
        assertThat(token.isValidFor(UserTokenType.EMAIL_CONFIRMATION, NOW)).isFalse();
    }

    @Test
    void givenUnexpiredToken_whenIsExpired_thenReturnsFalse() {
        UserToken token = tokenWith(UserTokenType.EMAIL_CONFIRMATION, NOW.plus(1, ChronoUnit.HOURS), null);

        assertThat(token.isExpired(NOW)).isFalse();
    }
}
