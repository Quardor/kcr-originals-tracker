package ru.quard0r.kcrbackend.users;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ru.quard0r.kcrbackend.common.error.GlobalExceptionHandler;
import ru.quard0r.kcrbackend.users.dto.UserCreateRequest;
import ru.quard0r.kcrbackend.users.dto.UserResponse;
import ru.quard0r.kcrbackend.users.model.Role;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    @Mock
    private UserService userService;

    @InjectMocks
    private UserController userController;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(userController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void createUserDelegatesToServiceAndReturnsCreatedWithBody() throws Exception {
        when(userService.create(any(UserCreateRequest.class)))
                .thenReturn(UserResponse.builder()
                        .id(5L)
                        .username("newop")
                        .displayName("\u041d\u043e\u0432\u044b\u0439 \u043e\u043f\u0435\u0440\u0430\u0442\u043e\u0440")
                        .role(Role.OPERATOR)
                        .build());

        mockMvc.perform(
                        post("/api/v1/users")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"username\":\"newop\",\"password\":\"password123\","
                                                + "\"displayName\":\"\u041d\u043e\u0432\u044b\u0439 \u043e\u043f\u0435\u0440\u0430\u0442\u043e\u0440\"}"))
                .andExpect(status().isCreated())
                .andExpect(
                        content()
                                .string(
                                        containsString(
                                                "\"displayName\":\"\u041d\u043e\u0432\u044b\u0439 \u043e\u043f\u0435\u0440\u0430\u0442\u043e\u0440\"")))
                .andExpect(content().string(containsString("\"role\":\"OPERATOR\"")));

        ArgumentCaptor<UserCreateRequest> captor = ArgumentCaptor.forClass(UserCreateRequest.class);
        verify(userService).create(captor.capture());
        assertEquals("newop", captor.getValue().username());
        assertEquals(
                "\u041d\u043e\u0432\u044b\u0439 \u043e\u043f\u0435\u0440\u0430\u0442\u043e\u0440",
                captor.getValue().displayName());
        assertEquals(Role.OPERATOR, captor.getValue().role());
    }

    @Test
    void createUserRejectsBlankDisplayNameWithValidationFailed() throws Exception {
        mockMvc.perform(post("/api/v1/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"newop\",\"password\":\"password123\",\"displayName\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("VALIDATION_FAILED")));

        verifyNoInteractions(userService);
    }

    @Test
    void createUserRejectsShortPasswordAndShortUsernameWithValidationFailed() throws Exception {
        mockMvc.perform(
                        post("/api/v1/users")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"username\":\"no\",\"password\":\"short\",\"displayName\":\"\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("VALIDATION_FAILED")));

        verifyNoInteractions(userService);
    }

    @Test
    void getUsersDelegatesToService() throws Exception {
        when(userService.getAll())
                .thenReturn(List.of(UserResponse.builder()
                        .id(1L)
                        .username("admin")
                        .displayName("\u0410\u0434\u043c\u0438\u043d\u0438\u0441\u0442\u0440\u0430\u0442\u043e\u0440")
                        .role(Role.ADMIN)
                        .build()));

        ResponseEntity<List<UserResponse>> result = userController.getUsers();

        assertEquals(200, result.getStatusCode().value());
        assertEquals(1, result.getBody().size());
        assertEquals(
                "\u0410\u0434\u043c\u0438\u043d\u0438\u0441\u0442\u0440\u0430\u0442\u043e\u0440",
                result.getBody().get(0).displayName());
    }
}
