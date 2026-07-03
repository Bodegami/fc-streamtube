package com.fcstreamtube.auth;

import com.fcstreamtube.application.ports.out.EmailGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@Testcontainers
class AuthConfirmE2ETest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @MockitoBean
    EmailGateway emailGateway;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("TRUNCATE TABLE user_tokens, users");
    }

    private UUID seedUser(String email, boolean emailConfirmed) {
        UUID userId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO users (id, name, email, password_hash, email_confirmed) VALUES (?, ?, ?, ?, ?)",
                userId, "Alice", email, "{bcrypt}hashed", emailConfirmed);
        return userId;
    }

    private void seedConfirmationToken(UUID userId, String tokenValue, Instant expiresAt, Instant usedAt) {
        jdbcTemplate.update(
                "INSERT INTO user_tokens (id, user_id, token, type, expires_at, used_at) VALUES (?, ?, ?, 'EMAIL_CONFIRMATION', ?, ?)",
                UUID.randomUUID(), userId, tokenValue,
                OffsetDateTime.ofInstant(expiresAt, java.time.ZoneOffset.UTC),
                usedAt == null ? null : OffsetDateTime.ofInstant(usedAt, java.time.ZoneOffset.UTC));
    }

    // ─── Grupo 1: Confirmação de conta ─────────────────────────────────────────

    @Test
    void givenValidToken_whenConfirm_thenReturns204AndMarksEmailConfirmedAndTokenUsed() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        UUID userId = seedUser(email, false);
        String token = UUID.randomUUID().toString();
        seedConfirmationToken(userId, token, Instant.now().plus(24, ChronoUnit.HOURS), null);

        mockMvc.perform(get("/api/auth/confirm").param("token", token))
                .andExpect(status().isNoContent());

        Boolean emailConfirmed = jdbcTemplate.queryForObject(
                "SELECT email_confirmed FROM users WHERE id = ?", Boolean.class, userId);
        assertThat(emailConfirmed).isTrue();

        OffsetDateTime usedAt = jdbcTemplate.queryForObject(
                "SELECT used_at FROM user_tokens WHERE token = ?", OffsetDateTime.class, token);
        assertThat(usedAt).isNotNull();
    }

    @Test
    void givenExpiredToken_whenConfirm_thenReturns410WithInvalidTokenProblem() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        UUID userId = seedUser(email, false);
        String token = UUID.randomUUID().toString();
        seedConfirmationToken(userId, token, Instant.now().minus(1, ChronoUnit.HOURS), null);

        mockMvc.perform(get("/api/auth/confirm").param("token", token))
                .andExpect(status().isGone())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.title").value("Invalid Token"));

        Boolean emailConfirmed = jdbcTemplate.queryForObject(
                "SELECT email_confirmed FROM users WHERE id = ?", Boolean.class, userId);
        assertThat(emailConfirmed).isFalse();
    }

    @Test
    void givenAlreadyUsedToken_whenConfirm_thenReturns410WithInvalidTokenProblem() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        UUID userId = seedUser(email, false);
        String token = UUID.randomUUID().toString();
        seedConfirmationToken(userId, token,
                Instant.now().plus(24, ChronoUnit.HOURS), Instant.now().minus(5, ChronoUnit.MINUTES));

        mockMvc.perform(get("/api/auth/confirm").param("token", token))
                .andExpect(status().isGone())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.title").value("Invalid Token"));

        Boolean emailConfirmed = jdbcTemplate.queryForObject(
                "SELECT email_confirmed FROM users WHERE id = ?", Boolean.class, userId);
        assertThat(emailConfirmed).isFalse();
    }

    @Test
    void givenUnknownToken_whenConfirm_thenReturns410WithInvalidTokenProblem() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        UUID userId = seedUser(email, false);

        mockMvc.perform(get("/api/auth/confirm").param("token", UUID.randomUUID().toString()))
                .andExpect(status().isGone())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.title").value("Invalid Token"));

        Boolean emailConfirmed = jdbcTemplate.queryForObject(
                "SELECT email_confirmed FROM users WHERE id = ?", Boolean.class, userId);
        assertThat(emailConfirmed).isFalse();
    }

    @Test
    void givenMissingToken_whenConfirm_thenReturns400WithValidationProblem() throws Exception {
        mockMvc.perform(get("/api/auth/confirm"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andExpect(jsonPath("$.invalidFields.token").isNotEmpty());
    }

    @Test
    void givenBlankToken_whenConfirm_thenReturns400WithValidationProblem() throws Exception {
        mockMvc.perform(get("/api/auth/confirm").param("token", ""))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andExpect(jsonPath("$.invalidFields.token").isNotEmpty());
    }

    // ─── Grupo 2: Reenvio de confirmação ───────────────────────────────────────

    @Test
    void givenUnconfirmedUser_whenResendConfirmation_thenReturns202InvalidatesOldTokensAndSendsNewEmail() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        UUID userId = seedUser(email, false);
        String oldToken = UUID.randomUUID().toString();
        seedConfirmationToken(userId, oldToken, Instant.now().plus(24, ChronoUnit.HOURS), null);

        mockMvc.perform(post("/api/auth/resend-confirmation")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s"}
                                """.formatted(email)))
                .andExpect(status().isAccepted());

        Integer oldTokenCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_tokens WHERE token = ?", Integer.class, oldToken);
        assertThat(oldTokenCount).isZero();

        String newToken = jdbcTemplate.queryForObject(
                "SELECT token FROM user_tokens WHERE user_id = ? AND type = 'EMAIL_CONFIRMATION' AND used_at IS NULL AND expires_at > now()",
                String.class, userId);
        assertThat(newToken).isNotBlank();
        assertThat(newToken).isNotEqualTo(oldToken);

        verify(emailGateway).sendConfirmationEmail(eq(email), contains(newToken));
    }
}
