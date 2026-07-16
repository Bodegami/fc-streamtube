package com.fcstreamtube.domain.entities;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class UserTest {

    private User unconfirmedUser() {
        return new User(UUID.randomUUID(), "Alice", "alice@example.com", "{bcrypt}old-hash", false, Instant.now());
    }

    @Test
    void givenUser_whenWithPasswordHash_thenReturnsCopyWithNewHashAndOtherFieldsUnchanged() {
        User user = unconfirmedUser();

        User updated = user.withPasswordHash("{bcrypt}new-hash");

        assertThat(updated.id()).isEqualTo(user.id());
        assertThat(updated.name()).isEqualTo(user.name());
        assertThat(updated.email()).isEqualTo(user.email());
        assertThat(updated.emailConfirmed()).isEqualTo(user.emailConfirmed());
        assertThat(updated.createdAt()).isEqualTo(user.createdAt());
        assertThat(updated.passwordHash()).isEqualTo("{bcrypt}new-hash");
    }

    @Test
    void givenUnconfirmedUser_whenWithEmailConfirmed_thenReturnsCopyWithEmailConfirmedTrueAndOtherFieldsUnchanged() {
        User user = unconfirmedUser();

        User updated = user.withEmailConfirmed();

        assertThat(updated.id()).isEqualTo(user.id());
        assertThat(updated.name()).isEqualTo(user.name());
        assertThat(updated.email()).isEqualTo(user.email());
        assertThat(updated.passwordHash()).isEqualTo(user.passwordHash());
        assertThat(updated.createdAt()).isEqualTo(user.createdAt());
        assertThat(updated.emailConfirmed()).isTrue();
    }
}
