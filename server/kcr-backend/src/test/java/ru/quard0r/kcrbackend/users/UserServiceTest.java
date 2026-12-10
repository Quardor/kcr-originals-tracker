package ru.quard0r.kcrbackend.users;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.users.dto.UserCreateRequest;
import ru.quard0r.kcrbackend.users.dto.UserResponse;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;
import ru.quard0r.kcrbackend.users.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    private static final String RAW_PASSWORD = "password123";
    private static final String HASHED_PASSWORD = "{bcrypt}encoded-pw";

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private UserService userService;

    @Test
    void createSavesUserWithHashedPasswordAndNormalizedFields() {
        when(userRepository.existsByUsername("newop")).thenReturn(false);
        when(passwordEncoder.encode(RAW_PASSWORD)).thenReturn(HASHED_PASSWORD);
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        UserResponse response = userService.create(new UserCreateRequest(
                "  NewOp ",
                RAW_PASSWORD,
                "  \u041d\u043e\u0432\u044b\u0439 \u043e\u043f\u0435\u0440\u0430\u0442\u043e\u0440  ",
                " new@mail.com ",
                null));

        assertEquals("newop", response.username());
        assertEquals(
                "\u041d\u043e\u0432\u044b\u0439 \u043e\u043f\u0435\u0440\u0430\u0442\u043e\u0440",
                response.displayName());
        assertEquals(Role.OPERATOR, response.role());

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        User saved = captor.getValue();
        assertEquals("newop", saved.getUsername());
        assertEquals(HASHED_PASSWORD, saved.getPassword());
        assertEquals(
                "\u041d\u043e\u0432\u044b\u0439 \u043e\u043f\u0435\u0440\u0430\u0442\u043e\u0440",
                saved.getDisplayName());
        assertEquals("new@mail.com", saved.getEmail());
        assertEquals(Role.OPERATOR, saved.getRole());
    }

    @Test
    void createSavesAdminRoleWhenRequested() {
        when(userRepository.existsByUsername("chief")).thenReturn(false);
        when(passwordEncoder.encode(RAW_PASSWORD)).thenReturn(HASHED_PASSWORD);
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        UserResponse response = userService.create(new UserCreateRequest(
                "chief", RAW_PASSWORD, "\u0413\u043b\u0430\u0432\u043d\u044b\u0439", null, Role.ADMIN));

        assertEquals(Role.ADMIN, response.role());
    }

    @Test
    void createRejectsTakenUsername() {
        when(userRepository.existsByUsername("taken")).thenReturn(true);

        DomainException exception = assertThrows(
                DomainException.class,
                () -> userService.create(new UserCreateRequest(
                        "taken", RAW_PASSWORD, "\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440", null, null)));
        assertEquals(ErrorCode.USERNAME_ALREADY_TAKEN, exception.getErrorCode());
        verify(userRepository, never()).save(any());
    }

    @Test
    void createRejectsTakenEmail() {
        when(userRepository.existsByUsername("newop")).thenReturn(false);
        when(userRepository.existsByEmail("taken@mail.com")).thenReturn(true);

        DomainException exception = assertThrows(
                DomainException.class,
                () -> userService.create(new UserCreateRequest(
                        "newop",
                        RAW_PASSWORD,
                        "\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440",
                        "taken@mail.com",
                        null)));
        assertEquals(ErrorCode.EMAIL_ALREADY_TAKEN, exception.getErrorCode());
        verify(userRepository, never()).save(any());
    }

    @Test
    void createSkipsEmailCheckWhenEmailAbsent() {
        when(userRepository.existsByUsername("newop")).thenReturn(false);
        when(passwordEncoder.encode(RAW_PASSWORD)).thenReturn(HASHED_PASSWORD);
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        userService.create(new UserCreateRequest(
                "newop", RAW_PASSWORD, "\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440", "   ", null));

        verify(userRepository, never()).existsByEmail(any());
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertNull(captor.getValue().getEmail());
    }
}
