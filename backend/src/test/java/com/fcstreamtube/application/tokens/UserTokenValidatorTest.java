package com.fcstreamtube.application.tokens;

import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.exceptions.InvalidTokenException;
import com.fcstreamtube.domain.repositories.UserTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserTokenValidatorTest {

    @Mock UserTokenRepository userTokenRepository;

    UserTokenValidator validator;

    UUID userId;

    @BeforeEach
    void setUp() {
        validator = new UserTokenValidator(userTokenRepository);
        userId = UUID.randomUUID();
    }

    private UserToken tokenWith(UserTokenType type, Instant expiresAt, Instant usedAt) {
        return new UserToken(UUID.randomUUID(), userId, "opaque-token", type, expiresAt, usedAt);
    }

    @Test
    void givenValidToken_whenRequireValid_thenReturnsToken() {
        UserToken token = tokenWith(UserTokenType.PASSWORD_RESET, Instant.now().plus(1, ChronoUnit.HOURS), null);
        when(userTokenRepository.findByToken("opaque-token")).thenReturn(Optional.of(token));

        UserToken result = validator.requireValid("opaque-token", UserTokenType.PASSWORD_RESET, "Password reset");

        assertThat(result).isEqualTo(token);
    }

    @Test
    void givenUnknownToken_whenRequireValid_thenThrowsInvalidTokenExceptionWithNotFoundMessage() {
        when(userTokenRepository.findByToken("opaque-token")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> validator.requireValid("opaque-token", UserTokenType.PASSWORD_RESET, "Password reset"))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessage("Password reset token not found");
    }

    @Test
    void givenTokenOfDifferentType_whenRequireValid_thenThrowsInvalidTokenExceptionWithNotFoundMessage() {
        UserToken token = tokenWith(UserTokenType.EMAIL_CONFIRMATION, Instant.now().plus(1, ChronoUnit.HOURS), null);
        when(userTokenRepository.findByToken("opaque-token")).thenReturn(Optional.of(token));

        assertThatThrownBy(() -> validator.requireValid("opaque-token", UserTokenType.PASSWORD_RESET, "Password reset"))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessage("Password reset token not found");
    }

    @Test
    void givenExpiredToken_whenRequireValid_thenThrowsInvalidTokenExceptionWithExpiredMessage() {
        UserToken token = tokenWith(UserTokenType.PASSWORD_RESET, Instant.now().minus(1, ChronoUnit.HOURS), null);
        when(userTokenRepository.findByToken("opaque-token")).thenReturn(Optional.of(token));

        assertThatThrownBy(() -> validator.requireValid("opaque-token", UserTokenType.PASSWORD_RESET, "Password reset"))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessage("Password reset token expired");
    }

    @Test
    void givenAlreadyUsedToken_whenRequireValid_thenThrowsInvalidTokenExceptionWithAlreadyUsedMessage() {
        UserToken token = tokenWith(UserTokenType.PASSWORD_RESET,
                Instant.now().plus(1, ChronoUnit.HOURS), Instant.now().minus(5, ChronoUnit.MINUTES));
        when(userTokenRepository.findByToken("opaque-token")).thenReturn(Optional.of(token));

        assertThatThrownBy(() -> validator.requireValid("opaque-token", UserTokenType.PASSWORD_RESET, "Password reset"))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessage("Password reset token already used");
    }
}
