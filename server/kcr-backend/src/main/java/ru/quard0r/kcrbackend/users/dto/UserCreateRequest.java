package ru.quard0r.kcrbackend.users.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import ru.quard0r.kcrbackend.common.UserIdentityNormalizer;
import ru.quard0r.kcrbackend.users.model.Role;

public record UserCreateRequest (
        @NotBlank(message = "Username must not be blank")
        @Size(min = 3, max = 50, message = "Username must be between 3 and 50 characters")
        String username,

        @NotBlank(message = "Password must not be blank")
        @Size(min = 8, max = 100, message = "Password must be between 8 and 100 characters")
        String password,

        @NotBlank(message = "Display name must not be blank")
        @Size(max = 100, message = "Display name must be at most 100 characters")
        String displayName,

        @Email(message = "Email must be valid")
        String email,

        Role role
) {

    public UserCreateRequest {
        username = UserIdentityNormalizer.username(username);
        displayName = displayName == null ? null : displayName.trim();
        email = UserIdentityNormalizer.email(email);
        role = role == null ? Role.OPERATOR : role;
    }
}
