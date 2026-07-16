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
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@Testcontainers
class AuthPasswordRecoveryE2ETest {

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

    private UUID seedUser(String email, String passwordHash) {
        UUID userId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO users (id, name, email, password_hash, email_confirmed) VALUES (?, ?, ?, ?, ?)",
                userId, "Alice", email, passwordHash, true);
        return userId;
    }

    private void seedPasswordResetToken(UUID userId, String tokenValue, Instant expiresAt, Instant usedAt) {
        jdbcTemplate.update(
                "INSERT INTO user_tokens (id, user_id, token, type, expires_at, used_at) VALUES (?, ?, ?, 'PASSWORD_RESET', ?, ?)",
                UUID.randomUUID(), userId, tokenValue,
                OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC),
                usedAt == null ? null : OffsetDateTime.ofInstant(usedAt, ZoneOffset.UTC));
    }

    // ─── Grupo 1: Solicitação de reset ─────────────────────────────────────────

    @Test
    void givenExistingAndUnknownEmail_whenForgotPassword_thenBothReturn202Neutral() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        seedUser(email, "{bcrypt}old-hash");

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s"}
                                """.formatted(email)))
                .andExpect(status().isAccepted());

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"ghost-%s@example.com"}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isAccepted());
    }

    @Test
    void givenExistingEmail_whenForgotPassword_thenIssuesPasswordResetTokenAndSendsEmail() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        UUID userId = seedUser(email, "{bcrypt}old-hash");

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s"}
                                """.formatted(email)))
                .andExpect(status().isAccepted());

        String token = jdbcTemplate.queryForObject(
                "SELECT token FROM user_tokens WHERE user_id = ? AND type = 'PASSWORD_RESET' AND used_at IS NULL AND expires_at > now()",
                String.class, userId);
        assertThat(token).isNotBlank();

        verify(emailGateway).sendPasswordResetEmail(eq(email), contains(token));
    }

    // ─── Grupo 2: Redefinição de senha ─────────────────────────────────────────

    @Test
    void givenValidToken_whenResetPassword_thenReturns204MarksTokenUsedAndAllowsLoginWithNewPassword() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        UUID userId = seedUser(email, "{bcrypt}old-hash");
        String token = UUID.randomUUID().toString();
        seedPasswordResetToken(userId, token, Instant.now().plus(24, ChronoUnit.HOURS), null);

        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"token":"%s","password":"new-password123"}
                                """.formatted(token)))
                .andExpect(status().isNoContent());

        OffsetDateTime usedAt = jdbcTemplate.queryForObject(
                "SELECT used_at FROM user_tokens WHERE token = ?", OffsetDateTime.class, token);
        assertThat(usedAt).isNotNull();

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"new-password123"}
                                """.formatted(email)))
                .andExpect(status().isOk());
    }

    @Test
    void givenInvalidToken_whenResetPassword_thenReturns410WithInvalidTokenProblemAndLeavesPasswordUnchanged() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        UUID userId = seedUser(email, "{bcrypt}old-hash");
        String token = UUID.randomUUID().toString();
        seedPasswordResetToken(userId, token,
                Instant.now().plus(24, ChronoUnit.HOURS), Instant.now().minus(5, ChronoUnit.MINUTES));

        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"token":"%s","password":"new-password123"}
                                """.formatted(token)))
                .andExpect(status().isGone())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.title").value("Invalid Token"));

        String passwordHash = jdbcTemplate.queryForObject(
                "SELECT password_hash FROM users WHERE id = ?", String.class, userId);
        assertThat(passwordHash).isEqualTo("{bcrypt}old-hash");
    }
}
