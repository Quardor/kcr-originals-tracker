package ru.quard0r.kcrbackend.users.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import ru.quard0r.kcrbackend.users.model.Role;

class UserCreateRequestNormalizationTest {

    @Test
    void normalizesUsernameAndEmailAndTrimsDisplayName() {
        UserCreateRequest request = new UserCreateRequest(
                "  NewOp ",
                "password123",
                "  \u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440  ",
                " User@Mail.COM ",
                null);

        assertEquals("newop", request.username());
        assertEquals("\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440", request.displayName());
        assertEquals("user@mail.com", request.email());
        assertEquals(Role.OPERATOR, request.role());
    }

    @Test
    void treatsBlankEmailAsAbsentAndDefaultsRole() {
        UserCreateRequest request = new UserCreateRequest(
                "newop", "password123", "\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440", "   ", null);

        assertNull(request.email());
        assertEquals(Role.OPERATOR, request.role());
    }

    @Test
    void keepsProvidedRole() {
        UserCreateRequest request = new UserCreateRequest(
                "newop", "password123", "\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440", null, Role.ADMIN);

        assertEquals(Role.ADMIN, request.role());
    }
}
