package ru.quard0r.kcrbackend.clients;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ru.quard0r.kcrbackend.clients.dto.CallListClientResponse;
import ru.quard0r.kcrbackend.clients.dto.CallListSummaryResponse;
import ru.quard0r.kcrbackend.clients.dto.WorklistFilterRequest;
import ru.quard0r.kcrbackend.common.error.GlobalExceptionHandler;
import ru.quard0r.kcrbackend.security.CustomUserDetails;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

@ExtendWith(MockitoExtension.class)
class WorklistControllerTest {
    @Mock
    private ClientService clientService;

    @Mock
    private WorklistService worklistService;

    @InjectMocks
    private WorklistController worklistController;

    private User admin;
    private CustomUserDetails userDetails;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        admin = User.builder().id(1L).username("admin").role(Role.ADMIN).build();
        userDetails = new CustomUserDetails(admin);
        mockMvc = MockMvcBuilders.standaloneSetup(worklistController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void previewCallList_delegatesToService() {
        WorklistFilterRequest request = new WorklistFilterRequest(
                null, null, true, 1, 5.0, null, true, null, null, null, null, null, null, null, null, null);
        CallListClientResponse response = CallListClientResponse.builder()
                .clientId(10L)
                .kcrCode("AAA11111")
                .organizationName("ООО Ромашка")
                .build();

        when(worklistService.previewCallList(request)).thenReturn(List.of(response));

        ResponseEntity<List<CallListClientResponse>> result = worklistController.previewCallList(request);

        assertEquals(200, result.getStatusCode().value());
        assertEquals(1, result.getBody().size());
        assertEquals(10L, result.getBody().get(0).clientId());
    }

    @Test
    void generateCallList_delegatesToServiceWithAdminUser() {
        WorklistFilterRequest request = new WorklistFilterRequest(
                null, null, true, 1, 5.0, null, true, null, null, null, null, null, null, null, null, null);
        CallListSummaryResponse summary = CallListSummaryResponse.builder()
                .totalClients(1)
                .inWorkCount(1)
                .updatedAt(Instant.now())
                .updatedByDisplayName("admin")
                .clients(List.of())
                .build();

        when(worklistService.generateCallList(request, admin)).thenReturn(summary);

        ResponseEntity<CallListSummaryResponse> result = worklistController.generateCallList(request, userDetails);

        assertEquals(200, result.getStatusCode().value());
        assertEquals(1, result.getBody().totalClients());
        assertEquals(1, result.getBody().inWorkCount());
        assertEquals("admin", result.getBody().updatedByDisplayName());
    }

    @Test
    void getCallList_delegatesToService() {
        CallListSummaryResponse summary = CallListSummaryResponse.builder()
                .totalClients(0)
                .clients(List.of())
                .build();

        when(worklistService.getCallList(PageRequest.of(0, 20))).thenReturn(summary);

        ResponseEntity<CallListSummaryResponse> result = worklistController.getCallList(0, 20);

        assertEquals(200, result.getStatusCode().value());
        assertEquals(0, result.getBody().totalClients());
    }

    @Test
    void getCallList_passesRequestedPageAndSize() throws Exception {
        CallListSummaryResponse summary = CallListSummaryResponse.builder()
                .totalClients(1)
                .inWorkCount(1)
                .updatedAt(Instant.parse("2026-12-01T10:00:00Z"))
                .updatedByDisplayName("admin")
                .clients(List.of())
                .page(1)
                .size(5)
                .totalElements(1)
                .totalPages(1)
                .build();
        when(worklistService.getCallList(PageRequest.of(1, 5))).thenReturn(summary);

        mockMvc.perform(get("/api/v1/worklist/call-list").param("page", "1").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(content()
                        .json("{\"totalClients\":1,\"inWorkCount\":1,\"page\":1,\"size\":5,"
                                + "\"totalElements\":1,\"totalPages\":1}"));

        verify(worklistService).getCallList(PageRequest.of(1, 5));
    }

    @Test
    void getCallList_appliesDefaultPageAndSize() throws Exception {
        when(worklistService.getCallList(PageRequest.of(0, 20)))
                .thenReturn(CallListSummaryResponse.builder()
                        .totalClients(0)
                        .clients(List.of())
                        .page(0)
                        .size(20)
                        .totalElements(0)
                        .totalPages(0)
                        .build());

        mockMvc.perform(get("/api/v1/worklist/call-list"))
                .andExpect(status().isOk())
                .andExpect(content()
                        .json("{\"totalClients\":0,\"inWorkCount\":0,\"page\":0,\"size\":20,\"totalElements\":0}"));

        verify(worklistService).getCallList(PageRequest.of(0, 20));
    }

    @Test
    void clearCallList_delegatesToService() {
        ResponseEntity<Void> result = worklistController.clearCallList(userDetails);
        verify(worklistService).clearCallList(admin);
        assertEquals(204, result.getStatusCode().value());
    }

    @Test
    void previewCallList_rejectsNegativeMinDebtWith400() throws Exception {
        mockMvc.perform(post("/api/v1/worklist/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minDebt\":-1}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("\"code\":\"VALIDATION_FAILED\"")));
    }

    @Test
    void previewCallList_rejectsUntransferredPercentAbove100With400() throws Exception {
        mockMvc.perform(post("/api/v1/worklist/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minDebt\":1,\"minUntransferredPercent\":150.0}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("\"code\":\"VALIDATION_FAILED\"")));
    }

    @Test
    void previewCallList_acceptsRequestWithoutMinDebt() throws Exception {
        when(worklistService.previewCallList(ArgumentMatchers.any())).thenReturn(List.of());

        mockMvc.perform(post("/api/v1/worklist/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"search\":\"AAA\"}"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        verify(worklistService).previewCallList(ArgumentMatchers.any());
    }

    @Test
    void generateCallList_rejectsMaxUntransferredPercentAbove100With400() throws Exception {
        mockMvc.perform(post("/api/v1/worklist/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minDebt\":0,\"maxUntransferredPercent\":-5.0}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("\"code\":\"VALIDATION_FAILED\"")));
    }
}
