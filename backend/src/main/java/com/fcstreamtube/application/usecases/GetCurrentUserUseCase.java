package com.fcstreamtube.application.usecases;

import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.exceptions.UnauthenticatedException;
import com.fcstreamtube.domain.repositories.UserRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class GetCurrentUserUseCase {

    private final UserRepository userRepository;

    public GetCurrentUserUseCase(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public User execute(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new UnauthenticatedException("Authentication required"));
    }
}
