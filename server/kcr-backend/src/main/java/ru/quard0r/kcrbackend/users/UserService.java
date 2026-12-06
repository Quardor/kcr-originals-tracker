package ru.quard0r.kcrbackend.users;

import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.users.dto.UserCreateRequest;
import ru.quard0r.kcrbackend.users.dto.UserResponse;
import ru.quard0r.kcrbackend.users.model.User;
import ru.quard0r.kcrbackend.users.repository.UserRepository;

import java.util.List;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;

    private final PasswordEncoder passwordEncoder;

    public List<UserResponse> getAll() {
        return userRepository.findAllByOrderByUsernameAsc().stream()
                .map(UserResponse::from)
                .toList();
    }

    @Transactional
    public UserResponse create(UserCreateRequest request) {
        if (userRepository.existsByUsername(request.username())) {
            throw new DomainException(ErrorCode.USERNAME_ALREADY_TAKEN);
        }
        if (request.email() != null && userRepository.existsByEmail(request.email())) {
            throw new DomainException(ErrorCode.EMAIL_ALREADY_TAKEN);
        }
        User user = userRepository.save(User.builder()
                .username(request.username())
                .password(passwordEncoder.encode(request.password()))
                .displayName(request.displayName())
                .email(request.email())
                .role(request.role())
                .build());
        return UserResponse.from(user);
    }
}
