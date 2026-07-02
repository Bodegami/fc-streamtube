package com.fcstreamtube.auth;

import com.fcstreamtube.application.ports.out.EmailGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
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

import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@Testcontainers
class AuthRegisterE2ETest {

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

    // ─── Grupo 1: Cadastro de usuário ──────────────────────────────────────────

    @Test
    void givenValidBody_whenRegister_thenReturns201WithUserFields() throws Exception {
        String email = UUID.randomUUID() + "@example.com";

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Alice","email":"%s","password":"password123"}
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.name").value("Alice"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        String hash = jdbcTemplate.queryForObject(
                "SELECT password_hash FROM users WHERE email = ?", String.class, email);
        assertThat(hash).startsWith("{bcrypt}");
        assertThat(hash).doesNotContain("password123");

        Boolean emailConfirmed = jdbcTemplate.queryForObject(
                "SELECT email_confirmed FROM users WHERE email = ?", Boolean.class, email);
        assertThat(emailConfirmed).isFalse();
    }

    @Test
    void givenValidBody_whenRegister_thenTokenAndConfirmationEmailDispatched() throws Exception {
        String email = UUID.randomUUID() + "@example.com";

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Alice","email":"%s","password":"password123"}
                                """.formatted(email)))
                .andExpect(status().isCreated());

        String userId = jdbcTemplate.queryForObject(
                "SELECT id::text FROM users WHERE email = ?", String.class, email);
        assertThat(userId).isNotNull();

        String token = jdbcTemplate.queryForObject(
                "SELECT token FROM user_tokens WHERE user_id = ? AND type = 'EMAIL_CONFIRMATION'",
                String.class, UUID.fromString(userId));
        assertThat(token).isNotBlank();

        verify(emailGateway).sendConfirmationEmail(eq(email), contains(token));
    }

    // ─── Grupo 2: Erros de cadastro ────────────────────────────────────────────

    @Test
    void givenDuplicateEmail_whenRegister_thenReturns409() throws Exception {
        String body = """
                {"name":"Alice","email":"alice@example.com","password":"password123"}
                """;

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409));

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email = 'alice@example.com'", Integer.class);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void givenConcurrentRegistration_whenSameEmail_thenExactlyOneSucceedsAndOneConflicts() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        String body = """
                {"name":"Alice","email":"%s","password":"password123"}
                """.formatted(email);

        List<Integer> statusCodes = Collections.synchronizedList(new ArrayList<>());
        CyclicBarrier barrier = new CyclicBarrier(2);
        CountDownLatch done = new CountDownLatch(2);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        for (int i = 0; i < 2; i++) {
            executor.submit(() -> {
                try {
                    barrier.await();
                    MvcResult result = mockMvc.perform(post("/api/auth/register")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn();
                    statusCodes.add(result.getResponse().getStatus());
                } catch (Exception e) {
                    statusCodes.add(500);
                } finally {
                    done.countDown();
                }
            });
        }

        done.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(statusCodes).containsExactlyInAnyOrder(201, 409);
        verify(emailGateway, times(1)).sendConfirmationEmail(eq(email), any());

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void givenInvalidBody_whenRegister_thenReturns400WithInvalidFields() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Alice","email":"not-an-email","password":"short"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.invalidFields.email").isNotEmpty())
                .andExpect(jsonPath("$.invalidFields.password").isNotEmpty());
    }
}
