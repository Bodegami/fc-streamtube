package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.tokens.UserTokenValidator;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.exceptions.InvalidTokenException;
import com.fcstreamtube.domain.repositories.UserRepository;
import com.fcstreamtube.domain.repositories.UserTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ResetPasswordUseCaseTest {

    @Mock UserRepository userRepository;
    @Mock UserTokenRepository userTokenRepository;
    @Mock UserTokenValidator userTokenValidator;
    @Mock PasswordEncoder passwordEncoder;

    ResetPasswordUseCase useCase;

    UUID userId;
    User user;

    @BeforeEach
    void setUp() {
        useCase = new ResetPasswordUseCase(userRepository, userTokenRepository, userTokenValidator, passwordEncoder);
        userId = UUID.randomUUID();
        user = new User(userId, "Alice", "alice@example.com", "{bcrypt}old-hash", true, Instant.now());
    }

    private UserToken validToken() {
        return new UserToken(UUID.randomUUID(), userId, "opaque-token",
                UserTokenType.PASSWORD_RESET, Instant.now().plus(1, ChronoUnit.HOURS), null);
    }

    @Test
    void givenValidToken_whenExecute_thenRehashesPasswordAndMarksTokenUsed() {
        UserToken token = validToken();
        when(userTokenValidator.requireValid("opaque-token", UserTokenType.PASSWORD_RESET, "Password reset"))
                .thenReturn(token);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.encode("new-password123")).thenReturn("{bcrypt}new-hash");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(userTokenRepository.save(any(UserToken.class))).thenAnswer(inv -> inv.getArgument(0));

        useCase.execute("opaque-token", "new-password123");

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        assertThat(userCaptor.getValue().id()).isEqualTo(userId);
        assertThat(userCaptor.getValue().passwordHash()).isEqualTo("{bcrypt}new-hash");

        ArgumentCaptor<UserToken> tokenCaptor = ArgumentCaptor.forClass(UserToken.class);
        verify(userTokenRepository).save(tokenCaptor.capture());
        assertThat(tokenCaptor.getValue().id()).isEqualTo(token.id());
        assertThat(tokenCaptor.getValue().usedAt()).isNotNull();
    }

    @Test
    void givenInvalidToken_whenExecute_thenPropagatesInvalidTokenExceptionWithoutSaving() {
        when(userTokenValidator.requireValid("opaque-token", UserTokenType.PASSWORD_RESET, "Password reset"))
                .thenThrow(new InvalidTokenException("Password reset token not found"));

        assertThatThrownBy(() -> useCase.execute("opaque-token", "new-password123"))
                .isInstanceOf(InvalidTokenException.class);

        verify(userRepository, never()).save(any());
        verify(userTokenRepository, never()).save(any());
    }

    @Test
    void givenUnknownUserForValidToken_whenExecute_thenThrowsInvalidTokenException() {
        UserToken token = validToken();
        when(userTokenValidator.requireValid("opaque-token", UserTokenType.PASSWORD_RESET, "Password reset"))
                .thenReturn(token);
        when(userRepository.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute("opaque-token", "new-password123"))
                .isInstanceOf(InvalidTokenException.class);

        verify(userRepository, never()).save(any());
        verify(userTokenRepository, never()).save(any());
    }
}
