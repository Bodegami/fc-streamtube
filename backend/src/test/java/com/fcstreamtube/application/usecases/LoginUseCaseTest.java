package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.ports.out.TokenIssuer;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.exceptions.InvalidCredentialsException;
import com.fcstreamtube.domain.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LoginUseCaseTest {

    @Mock UserRepository userRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock TokenIssuer tokenIssuer;

    LoginUseCase useCase;

    @BeforeEach
    void setUp() {
        useCase = new LoginUseCase(userRepository, passwordEncoder, tokenIssuer);
    }

    @Test
    void givenValidCredentials_whenExecute_thenReturnsUserAndAccessToken() {
        UUID userId = UUID.randomUUID();
        User user = new User(userId, "Alice", "alice@example.com", "{bcrypt}hashed", true, Instant.now());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("password123", "{bcrypt}hashed")).thenReturn(true);
        when(tokenIssuer.issueAccessToken(userId, "alice@example.com")).thenReturn("signed-jwt-token");

        LoginUseCase.Result result = useCase.execute("alice@example.com", "password123");

        assertThat(result.user()).isEqualTo(user);
        assertThat(result.accessToken()).isEqualTo("signed-jwt-token");
    }

    @Test
    void givenUnknownEmail_whenExecute_thenThrowsInvalidCredentialsException() {
        when(userRepository.findByEmail("unknown@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute("unknown@example.com", "password123"))
                .isInstanceOf(InvalidCredentialsException.class);

        verify(tokenIssuer, never()).issueAccessToken(any(), any());
    }

    @Test
    void givenWrongPassword_whenExecute_thenThrowsInvalidCredentialsException() {
        UUID userId = UUID.randomUUID();
        User user = new User(userId, "Alice", "alice@example.com", "{bcrypt}hashed", true, Instant.now());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrong-password", "{bcrypt}hashed")).thenReturn(false);

        assertThatThrownBy(() -> useCase.execute("alice@example.com", "wrong-password"))
                .isInstanceOf(InvalidCredentialsException.class);

        verify(tokenIssuer, never()).issueAccessToken(any(), any());
    }
}
