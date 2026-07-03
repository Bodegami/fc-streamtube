package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.ports.out.EmailGateway;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.repositories.UserRepository;
import com.fcstreamtube.domain.repositories.UserTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ResendConfirmationUseCaseTest {

    @Mock UserRepository userRepository;
    @Mock UserTokenRepository userTokenRepository;
    @Mock EmailGateway emailGateway;

    ResendConfirmationUseCase useCase;

    @BeforeEach
    void setUp() {
        useCase = new ResendConfirmationUseCase(
                userRepository, userTokenRepository, emailGateway, "http://localhost:8080");
    }

    @Test
    void givenUnconfirmedUser_whenExecute_thenInvalidatesOldTokensIssuesNewAndSendsEmail() {
        UUID userId = UUID.randomUUID();
        User user = new User(userId, "Alice", "alice@example.com", "{bcrypt}hashed", false, Instant.now());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(userTokenRepository.save(any(UserToken.class))).thenAnswer(inv -> inv.getArgument(0));

        useCase.execute("alice@example.com");

        verify(userTokenRepository).deleteByUserIdAndType(userId, UserTokenType.EMAIL_CONFIRMATION);

        ArgumentCaptor<UserToken> tokenCaptor = ArgumentCaptor.forClass(UserToken.class);
        verify(userTokenRepository).save(tokenCaptor.capture());
        UserToken newToken = tokenCaptor.getValue();
        assertThat(newToken.userId()).isEqualTo(userId);
        assertThat(newToken.type()).isEqualTo(UserTokenType.EMAIL_CONFIRMATION);
        assertThat(newToken.tokenValue()).isNotBlank();
        assertThat(newToken.expiresAt()).isAfter(Instant.now());
        assertThat(newToken.usedAt()).isNull();

        verify(emailGateway).sendConfirmationEmail(
                eq("alice@example.com"),
                contains(newToken.tokenValue()));
    }

    @Test
    void givenUnknownEmail_whenExecute_thenDoesNothing() {
        when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        useCase.execute("ghost@example.com");

        verify(userTokenRepository, never()).deleteByUserIdAndType(any(), any());
        verify(userTokenRepository, never()).save(any());
        verify(emailGateway, never()).sendConfirmationEmail(any(), any());
    }

    @Test
    void givenAlreadyConfirmedUser_whenExecute_thenDoesNothing() {
        User confirmed = new User(UUID.randomUUID(), "Alice", "alice@example.com",
                "{bcrypt}hashed", true, Instant.now());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(confirmed));

        useCase.execute("alice@example.com");

        verify(userTokenRepository, never()).deleteByUserIdAndType(any(), any());
        verify(userTokenRepository, never()).save(any());
        verify(emailGateway, never()).sendConfirmationEmail(any(), any());
    }
}
