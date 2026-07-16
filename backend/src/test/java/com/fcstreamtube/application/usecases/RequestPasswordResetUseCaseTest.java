package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.ports.out.EmailGateway;
import com.fcstreamtube.application.tokens.UserTokenIssuer;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RequestPasswordResetUseCaseTest {

    @Mock UserRepository userRepository;
    @Mock UserTokenIssuer userTokenIssuer;
    @Mock EmailGateway emailGateway;

    RequestPasswordResetUseCase useCase;

    @BeforeEach
    void setUp() {
        useCase = new RequestPasswordResetUseCase(
                userRepository, userTokenIssuer, emailGateway, "http://localhost:4200");
    }

    @Test
    void givenExistingEmail_whenExecute_thenIssuesPasswordResetTokenAndSendsEmail() {
        UUID userId = UUID.randomUUID();
        User user = new User(userId, "Alice", "alice@example.com", "{bcrypt}hashed", true, Instant.now());
        UserToken issuedToken = new UserToken(UUID.randomUUID(), userId, "new-token",
                UserTokenType.PASSWORD_RESET, Instant.now().plus(24, ChronoUnit.HOURS), null);
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(userTokenIssuer.issue(userId, UserTokenType.PASSWORD_RESET)).thenReturn(issuedToken);

        useCase.execute("alice@example.com");

        verify(userTokenIssuer).issue(userId, UserTokenType.PASSWORD_RESET);
        verify(emailGateway).sendPasswordResetEmail(
                eq("alice@example.com"),
                contains(issuedToken.tokenValue()));
    }

    @Test
    void givenUnknownEmail_whenExecute_thenDoesNothing() {
        when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        useCase.execute("ghost@example.com");

        verify(userTokenIssuer, never()).issue(any(), any());
        verify(emailGateway, never()).sendPasswordResetEmail(any(), any());
    }
}
