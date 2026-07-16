package com.fcstreamtube.application.usecases;

import com.fcstreamtube.application.tokens.UserTokenValidator;
import com.fcstreamtube.domain.entities.User;
import com.fcstreamtube.domain.entities.UserToken;
import com.fcstreamtube.domain.entities.UserTokenType;
import com.fcstreamtube.domain.exceptions.InvalidTokenException;
import com.fcstreamtube.domain.repositories.UserRepository;
import com.fcstreamtube.domain.repositories.UserTokenRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResetPasswordUseCase {

    private final UserRepository userRepository;
    private final UserTokenRepository userTokenRepository;
    private final UserTokenValidator userTokenValidator;
    private final PasswordEncoder passwordEncoder;

    public ResetPasswordUseCase(
            UserRepository userRepository,
            UserTokenRepository userTokenRepository,
            UserTokenValidator userTokenValidator,
            PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.userTokenRepository = userTokenRepository;
        this.userTokenValidator = userTokenValidator;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public void execute(String tokenValue, String newPassword) {
        UserToken token = userTokenValidator.requireValid(tokenValue, UserTokenType.PASSWORD_RESET, "Password reset");

        User user = userRepository.findById(token.userId())
                .orElseThrow(() -> new InvalidTokenException("User not found for password reset token"));

        String newPasswordHash = passwordEncoder.encode(newPassword);
        userRepository.save(user.withPasswordHash(newPasswordHash));
        userTokenRepository.save(token.markUsed());
    }
}
