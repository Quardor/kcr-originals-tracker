package ru.quard0r.kcrbackend.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import ru.quard0r.kcrbackend.auth.dto.LoginRequest;
import ru.quard0r.kcrbackend.auth.dto.AuthResponse;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;
import ru.quard0r.kcrbackend.users.repository.UserRepository;
import ru.quard0r.kcrbackend.security.CustomUserDetails;
import ru.quard0r.kcrbackend.security.JwtService;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final String RAW_PASSWORD = "password123";
    private static final String HASHED_PASSWORD = "$2a$10$hashedpassword";

    @Mock
    private UserRepository userRepository;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private RefreshTokenService refreshTokenService;

    @Mock
    private JwtService jwtService;

    @Mock
    private AccountLockoutService accountLockoutService;

    @InjectMocks
    private AuthService authService;

    private User user() {
        return User.builder()
                .username("user")
                .password(HASHED_PASSWORD)
                .email("user@mail.com")
                .role(Role.OPERATOR)
                .build();
    }

    @Test
    void logoutRevokesAllRefreshTokensOfTheUser() {
        User user = user();

        authService.logout(user);

        verify(refreshTokenService).revokeAllForUser(user);
    }

    @Test
    void loginReturnsTokensForValidCredentials() {
        User user = user();
        CustomUserDetails principal = new CustomUserDetails(user);
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
        when(authenticationManager.authenticate(any(Authentication.class))).thenReturn(authentication);
        when(jwtService.generateAccessToken(user)).thenReturn("access-token");
        when(refreshTokenService.createRefreshToken(user)).thenReturn("refresh-token");

        AuthResponse response = authService.login(new LoginRequest("user", RAW_PASSWORD));

        assertEquals("access-token", response.accessToken());
        assertEquals("refresh-token", response.refreshToken());
        verify(accountLockoutService).resetFailedLogins(user);
    }

    @Test
    void loginRejectsUnknownUser() {
        when(authenticationManager.authenticate(any(Authentication.class)))
                .thenThrow(new UsernameNotFoundException("User not found: ghost"));

        DomainException exception = assertThrows(DomainException.class,
                () -> authService.login(new LoginRequest("ghost", RAW_PASSWORD)));
        assertEquals(ErrorCode.INVALID_CREDENTIALS, exception.getErrorCode());
        verify(accountLockoutService).registerFailedLogin("ghost");
        verifyNoInteractions(jwtService, refreshTokenService);
    }

    @Test
    void loginRejectsWrongPassword() {
        when(authenticationManager.authenticate(any(Authentication.class)))
                .thenThrow(new BadCredentialsException("Bad credentials"));

        assertThrows(DomainException.class,
                () -> authService.login(new LoginRequest("user", RAW_PASSWORD)));
        verify(accountLockoutService).registerFailedLogin("user");
        verifyNoInteractions(jwtService, refreshTokenService);
    }

    @Test
    void loginFailureOnLockedAccountStillCountsAsFailedAttempt() {
        when(authenticationManager.authenticate(any(Authentication.class)))
                .thenThrow(new LockedException("Account is locked"));

        assertThrows(DomainException.class,
                () -> authService.login(new LoginRequest("user", RAW_PASSWORD)));

        verify(accountLockoutService).registerFailedLogin("user");
        verifyNoInteractions(jwtService, refreshTokenService);
    }

    @Test
    void refreshReturnsNewTokenPairForValidRefreshToken() {
        User user = user();
        when(refreshTokenService.rotate("old-refresh"))
                .thenReturn(Optional.of(new RefreshTokenService.RotationResult(user, "new-refresh")));
        when(jwtService.generateAccessToken(user)).thenReturn("new-access");

        AuthResponse response = authService.refresh("old-refresh");

        assertEquals("new-access", response.accessToken());
        assertEquals("new-refresh", response.refreshToken());
    }

    @Test
    void refreshRejectsUnknownOrRevokedRefreshToken() {
        when(refreshTokenService.rotate("bad-refresh")).thenReturn(Optional.empty());

        DomainException exception = assertThrows(DomainException.class,
                () -> authService.refresh("bad-refresh"));
        assertEquals(ErrorCode.INVALID_REFRESH_TOKEN, exception.getErrorCode());
        verifyNoInteractions(userRepository);
    }
}
