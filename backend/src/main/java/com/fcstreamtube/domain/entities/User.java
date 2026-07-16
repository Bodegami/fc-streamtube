package com.fcstreamtube.domain.entities;

import java.time.Instant;
import java.util.UUID;

public record User(
        UUID id,
        String name,
        String email,
        String passwordHash,
        boolean emailConfirmed,
        Instant createdAt
) {

    public User withPasswordHash(String newPasswordHash) {
        return new User(id, name, email, newPasswordHash, emailConfirmed, createdAt);
    }

    public User withEmailConfirmed() {
        return new User(id, name, email, passwordHash, true, createdAt);
    }
}
