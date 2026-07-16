package com.fcstreamtube.application.usecases;

import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.exceptions.UnauthenticatedException;
import com.fcstreamtube.domain.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GetCurrentUserUseCaseTest {

    @Mock UserRepository userRepository;

    GetCurrentUserUseCase useCase;

    @BeforeEach
    void setUp() {
        useCase = new GetCurrentUserUseCase(userRepository);
    }

    @Test
    void givenExistingUserId_whenExecute_thenReturnsUser() {
        UUID userId = UUID.randomUUID();
        User user = new User(userId, "Alice", "alice@example.com", "{bcrypt}hashed", true, Instant.now());
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        User result = useCase.execute(userId);

        assertThat(result).isEqualTo(user);
    }

    @Test
    void givenUnknownUserId_whenExecute_thenThrowsUnauthenticatedException() {
        UUID userId = UUID.randomUUID();
        when(userRepository.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(userId))
                .isInstanceOf(UnauthenticatedException.class);
    }
}
