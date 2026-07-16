package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.ports.out.EmailGateway;
import com.fcstreamtube.application.tokens.UserTokenIssuer;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.exceptions.EmailAlreadyExistsException;
import com.fcstreamtube.domain.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RegisterUserUseCaseTest {

    @Mock UserRepository userRepository;
    @Mock UserTokenIssuer userTokenIssuer;
    @Mock PasswordEncoder passwordEncoder;
    @Mock EmailGateway emailGateway;

    RegisterUserUseCase useCase;

    @BeforeEach
    void setUp() {
        useCase = new RegisterUserUseCase(
                userRepository, userTokenIssuer, passwordEncoder, emailGateway,
                "http://localhost:8080");
    }

    @Test
    void givenValidInput_whenExecute_thenUserPersistedWithHashedPassword() {
        UUID userId = UUID.randomUUID();
        User savedUser = new User(userId, "Alice", "alice@example.com", "{bcrypt}hashed", false, Instant.now());
        when(userRepository.existsByEmail("alice@example.com")).thenReturn(false);
        when(passwordEncoder.encode("password123")).thenReturn("{bcrypt}hashed");
        when(userRepository.save(any(User.class))).thenReturn(savedUser);
        when(userTokenIssuer.issue(any(UUID.class), any(UserTokenType.class))).thenReturn(new UserToken(
                UUID.randomUUID(), userId, "opaque-token", UserTokenType.EMAIL_CONFIRMATION,
                Instant.now().plus(24, ChronoUnit.HOURS), null));

        User result = useCase.execute("Alice", "alice@example.com", "password123");

        assertThat(result.id()).isEqualTo(userId);
        assertThat(result.email()).isEqualTo("alice@example.com");
        assertThat(result.name()).isEqualTo("Alice");
        assertThat(result.emailConfirmed()).isFalse();

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        assertThat(userCaptor.getValue().passwordHash()).isEqualTo("{bcrypt}hashed");
        assertThat(userCaptor.getValue().passwordHash()).doesNotContain("password123");
    }

    @Test
    void givenValidInput_whenExecute_thenConfirmationTokenIssuedAndEmailDispatched() {
        UUID userId = UUID.randomUUID();
        User savedUser = new User(userId, "Alice", "alice@example.com", "{bcrypt}hashed", false, Instant.now());
        UserToken issuedToken = new UserToken(UUID.randomUUID(), userId, "opaque-token",
                UserTokenType.EMAIL_CONFIRMATION, Instant.now().plus(24, ChronoUnit.HOURS), null);
        when(userRepository.existsByEmail(any())).thenReturn(false);
        when(passwordEncoder.encode(any())).thenReturn("{bcrypt}hashed");
        when(userRepository.save(any())).thenReturn(savedUser);
        when(userTokenIssuer.issue(userId, UserTokenType.EMAIL_CONFIRMATION)).thenReturn(issuedToken);

        useCase.execute("Alice", "alice@example.com", "password123");

        verify(userTokenIssuer).issue(userId, UserTokenType.EMAIL_CONFIRMATION);
        verify(emailGateway).sendConfirmationEmail(
                eq("alice@example.com"),
                contains(issuedToken.tokenValue()));
    }

    @Test
    void givenDuplicateEmail_whenExecute_thenThrowsEmailAlreadyExistsException() {
        when(userRepository.existsByEmail("alice@example.com")).thenReturn(true);

        assertThatThrownBy(() -> useCase.execute("Alice", "alice@example.com", "password123"))
                .isInstanceOf(EmailAlreadyExistsException.class);

        verify(userRepository, never()).save(any());
        verify(emailGateway, never()).sendConfirmationEmail(any(), any());
    }

    @Test
    void givenConcurrentRegistration_whenSaveThrowsConstraintViolation_thenThrowsEmailAlreadyExistsException() {
        when(userRepository.existsByEmail("alice@example.com")).thenReturn(false);
        when(passwordEncoder.encode(any())).thenReturn("{bcrypt}hashed");
        when(userRepository.save(any(User.class)))
                .thenThrow(new DataIntegrityViolationException("unique constraint violation"));

        assertThatThrownBy(() -> useCase.execute("Alice", "alice@example.com", "password123"))
                .isInstanceOf(EmailAlreadyExistsException.class);

        verify(emailGateway, never()).sendConfirmationEmail(any(), any());
    }
}
