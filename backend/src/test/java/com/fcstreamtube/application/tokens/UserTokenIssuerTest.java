package com.fcstreamtube.application.tokens;

import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.repositories.UserTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserTokenIssuerTest {

    @Mock UserTokenRepository userTokenRepository;

    UserTokenIssuer issuer;

    @BeforeEach
    void setUp() {
        issuer = new UserTokenIssuer(userTokenRepository, 24);
    }

    @Test
    void givenUserAndType_whenIssue_thenInvalidatesOldTokensAndSavesNewOpaqueTokenWithTtl() {
        UUID userId = UUID.randomUUID();
        when(userTokenRepository.save(any(UserToken.class))).thenAnswer(inv -> inv.getArgument(0));

        UserToken result = issuer.issue(userId, UserTokenType.PASSWORD_RESET);

        verify(userTokenRepository).deleteByUserIdAndType(userId, UserTokenType.PASSWORD_RESET);

        ArgumentCaptor<UserToken> tokenCaptor = ArgumentCaptor.forClass(UserToken.class);
        verify(userTokenRepository).save(tokenCaptor.capture());
        UserToken saved = tokenCaptor.getValue();
        assertThat(saved.userId()).isEqualTo(userId);
        assertThat(saved.type()).isEqualTo(UserTokenType.PASSWORD_RESET);
        assertThat(saved.tokenValue()).isNotBlank();
        assertThat(saved.usedAt()).isNull();
        assertThat(saved.expiresAt()).isAfter(Instant.now().plus(23, ChronoUnit.HOURS));
        assertThat(saved.expiresAt()).isBefore(Instant.now().plus(25, ChronoUnit.HOURS));

        assertThat(result).isEqualTo(saved);
    }

    @Test
    void givenCustomTtl_whenIssue_thenExpiresAtRespectsConfiguredTtl() {
        UserTokenIssuer shortLivedIssuer = new UserTokenIssuer(userTokenRepository, 1);
        UUID userId = UUID.randomUUID();
        when(userTokenRepository.save(any(UserToken.class))).thenAnswer(inv -> inv.getArgument(0));

        UserToken result = shortLivedIssuer.issue(userId, UserTokenType.EMAIL_CONFIRMATION);

        assertThat(result.expiresAt()).isAfter(Instant.now().plus(30, ChronoUnit.MINUTES));
        assertThat(result.expiresAt()).isBefore(Instant.now().plus(90, ChronoUnit.MINUTES));
    }
}
