package ru.quard0r.kcrbackend.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.quard0r.kcrbackend.auth.dto.AuthResponse;
import ru.quard0r.kcrbackend.auth.dto.LoginRequest;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.security.CustomUserDetails;
import ru.quard0r.kcrbackend.security.JwtService;
import ru.quard0r.kcrbackend.users.model.User;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final AuthenticationManager authenticationManager;

    private final RefreshTokenService refreshTokenService;
    private final JwtService jwtService;
    private final AccountLockoutService accountLockoutService;

    @Transactional
    public AuthResponse login(LoginRequest request) {
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.username(), request.password()));
        } catch (AuthenticationException e) {
            accountLockoutService.registerFailedLogin(request.username());
            throw new DomainException(ErrorCode.INVALID_CREDENTIALS);
        }
        User user = ((CustomUserDetails) authentication.getPrincipal()).user();
        accountLockoutService.resetFailedLogins(user);
        return issueTokens(user);
    }

    public AuthResponse refresh(String refreshToken) {
        RefreshTokenService.RotationResult rotation = refreshTokenService
                .rotate(refreshToken)
                .orElseThrow(() -> new DomainException(ErrorCode.INVALID_REFRESH_TOKEN));

        return AuthResponse.builder()
                .accessToken(jwtService.generateAccessToken(rotation.user()))
                .refreshToken(rotation.refreshToken())
                .build();
    }

    @Transactional
    public void logout(User user) {
        refreshTokenService.revokeAllForUser(user);
    }

    private AuthResponse issueTokens(User user) {
        return AuthResponse.builder()
                .accessToken(jwtService.generateAccessToken(user))
                .refreshToken(refreshTokenService.createRefreshToken(user))
                .build();
    }
}
