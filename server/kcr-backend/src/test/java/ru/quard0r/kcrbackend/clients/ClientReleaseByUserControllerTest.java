package ru.quard0r.kcrbackend.clients;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import ru.quard0r.kcrbackend.clients.dto.ReleaseByUserRequest;
import ru.quard0r.kcrbackend.clients.dto.ReleaseByUserResponse;
import ru.quard0r.kcrbackend.common.error.GlobalExceptionHandler;
import ru.quard0r.kcrbackend.security.CustomUserDetails;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

@ExtendWith(MockitoExtension.class)
class ClientReleaseByUserControllerTest {

    @Mock
    private ClientService clientService;

    @InjectMocks
    private ClientController clientController;

    private User admin;
    private CustomUserDetails userDetails;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        admin = User.builder()
                .id(1L)
                .username("admin")
                .displayName("\u0410\u0434\u043c\u0438\u043d\u0438\u0441\u0442\u0440\u0430\u0442\u043e\u0440")
                .role(Role.ADMIN)
                .build();
        userDetails = new CustomUserDetails(admin);
        mockMvc = MockMvcBuilders.standaloneSetup(clientController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void releaseByUserDelegatesToServiceWithAuthenticatedAdminAndReturnsCount() {
        when(clientService.releaseByUser(any(ReleaseByUserRequest.class), any(User.class)))
                .thenReturn(ReleaseByUserResponse.builder()
                        .userId(7L)
                        .releasedCount(3)
                        .build());

        ResponseEntity<ReleaseByUserResponse> result =
                clientController.releaseByUser(new ReleaseByUserRequest(7L), userDetails);

        assertEquals(200, result.getStatusCode().value());
        assertEquals(7L, result.getBody().userId());
        assertEquals(3, result.getBody().releasedCount());

        ArgumentCaptor<ReleaseByUserRequest> requestCaptor = ArgumentCaptor.forClass(ReleaseByUserRequest.class);
        ArgumentCaptor<User> authorCaptor = ArgumentCaptor.forClass(User.class);
        verify(clientService).releaseByUser(requestCaptor.capture(), authorCaptor.capture());
        assertEquals(7L, requestCaptor.getValue().userId());
        assertSame(admin, authorCaptor.getValue());
    }

    @Test
    void releaseByUserRejectsMissingUserIdWithValidationFailed() throws Exception {
        mockMvc.perform(post("/api/v1/clients/release-by-user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("VALIDATION_FAILED")));

        verifyNoInteractions(clientService);
    }
}
