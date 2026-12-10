package ru.quard0r.kcrbackend.emails;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ru.quard0r.kcrbackend.common.error.GlobalExceptionHandler;
import ru.quard0r.kcrbackend.emails.dto.EmailDraftCreateRequest;
import ru.quard0r.kcrbackend.emails.dto.EmailDraftResponse;
import ru.quard0r.kcrbackend.emails.dto.EmailExtraResponse;
import ru.quard0r.kcrbackend.emails.dto.EmailTemplateResponse;
import ru.quard0r.kcrbackend.emails.dto.EmailTemplatesResponse;
import ru.quard0r.kcrbackend.emails.model.EmailDraftStatus;
import ru.quard0r.kcrbackend.security.CustomUserDetails;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

@ExtendWith(MockitoExtension.class)
class EmailControllerTest {

    @Mock
    private EmailService emailService;

    @InjectMocks
    private EmailController emailController;

    private User operator;
    private CustomUserDetails userDetails;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        operator = User.builder()
                .id(7L)
                .username("operator")
                .displayName("Оператор Оп")
                .password("password123")
                .role(Role.OPERATOR)
                .build();
        userDetails = new CustomUserDetails(operator);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(userDetails, "N/A", userDetails.getAuthorities()));
        mockMvc = MockMvcBuilders.standaloneSetup(emailController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void findTemplates_returnsTemplatesWithExtrasWithoutDefaults() throws Exception {
        EmailTemplatesResponse response = new EmailTemplatesResponse(List.of(
                EmailTemplateResponse.from(
                        ru.quard0r.kcrbackend.emails.model.EmailTemplate.builder()
                                .code("CALL_MISSED")
                                .name("Если не дозвонились")
                                .subject("Сертификаты {{organizationName}}")
                                .build(),
                        List.of()),
                EmailTemplateResponse.from(
                        ru.quard0r.kcrbackend.emails.model.EmailTemplate.builder()
                                .code("CALL_SUMMARY")
                                .name("После звонка")
                                .subject("Сертификаты {{organizationName}}")
                                .build(),
                        List.of(new EmailExtraResponse("deadline", "Срок передачи документов", true)))));

        when(emailService.listTemplates()).thenReturn(response);

        mockMvc.perform(get("/api/v1/email-templates"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.templates[0].code").value("CALL_MISSED"))
                .andExpect(jsonPath("$.templates[0].extras").isEmpty())
                .andExpect(jsonPath("$.templates[1].code").value("CALL_SUMMARY"))
                .andExpect(jsonPath("$.templates[1].extras[0].key").value("deadline"))
                .andExpect(jsonPath("$.templates[1].extras[0].required").value(true))
                .andExpect(jsonPath("$.defaults").doesNotExist());
    }

    @Test
    void createDraft_passesRequestAndPrincipal_returns201() throws Exception {
        EmailDraftResponse draft = EmailDraftResponse.builder()
                .id(10L)
                .clientId(3L)
                .templateCode("CALL_MISSED")
                .templateName("Если не дозвонились")
                .recipientEmail("client@example.ru")
                .subject("Тема")
                .body("Текст")
                .status(EmailDraftStatus.PENDING)
                .createdAt(Instant.parse("2026-12-06T09:00:00Z"))
                .build();
        when(emailService.createDraft(
                        org.mockito.ArgumentMatchers.eq(3L),
                        org.mockito.ArgumentMatchers.any(EmailDraftCreateRequest.class),
                        org.mockito.ArgumentMatchers.eq(operator)))
                .thenReturn(draft);

        mockMvc.perform(post("/api/v1/clients/3/emails/drafts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"templateCode":"CALL_MISSED","recipientEmail":"client@example.ru",
                                 "extras":{"period":"за 3 квартал 2026 года"}}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(10))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.templateName").value("Если не дозвонились"));

        ArgumentCaptor<EmailDraftCreateRequest> requestCaptor = ArgumentCaptor.forClass(EmailDraftCreateRequest.class);
        verify(emailService)
                .createDraft(
                        org.mockito.ArgumentMatchers.eq(3L),
                        requestCaptor.capture(),
                        org.mockito.ArgumentMatchers.eq(operator));
        assertEquals("CALL_MISSED", requestCaptor.getValue().templateCode());
        assertEquals("client@example.ru", requestCaptor.getValue().recipientEmail());
        assertEquals(
                Map.of("period", "за 3 квартал 2026 года"),
                requestCaptor.getValue().extras());
    }

    @Test
    void findDrafts_returnsDraftList() throws Exception {
        EmailDraftResponse draft = EmailDraftResponse.builder()
                .id(10L)
                .clientId(3L)
                .templateCode("CALL_MISSED")
                .templateName("Если не дозвонились")
                .recipientEmail("client@example.ru")
                .subject("Тема")
                .body("Текст")
                .status(EmailDraftStatus.PENDING)
                .createdAt(Instant.parse("2026-12-06T09:00:00Z"))
                .build();
        when(emailService.listDrafts(3L, operator)).thenReturn(List.of(draft));

        mockMvc.perform(get("/api/v1/clients/3/emails/drafts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(10))
                .andExpect(jsonPath("$[0].recipientEmail").value("client@example.ru"));
    }

    @Test
    void sendDraft_returnsSentDraft() throws Exception {
        EmailDraftResponse sent = EmailDraftResponse.builder()
                .id(10L)
                .clientId(3L)
                .templateCode("CALL_MISSED")
                .templateName("Если не дозвонились")
                .recipientEmail("client@example.ru")
                .subject("Тема")
                .body("Текст")
                .status(EmailDraftStatus.SENT)
                .createdAt(Instant.parse("2026-12-06T09:00:00Z"))
                .sentAt(Instant.parse("2026-12-06T09:05:00Z"))
                .build();
        when(emailService.sendDraft(3L, 10L, operator)).thenReturn(sent);

        mockMvc.perform(post("/api/v1/clients/3/emails/drafts/10/send"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.sentAt").value("2026-12-06T09:05:00Z"));
    }

    @Test
    void sendDraft_mapsMailNotConfiguredTo503() throws Exception {
        when(emailService.sendDraft(3L, 10L, operator))
                .thenThrow(new ru.quard0r.kcrbackend.common.error.DomainException(
                        ru.quard0r.kcrbackend.common.error.ErrorCode.MAIL_NOT_CONFIGURED));

        mockMvc.perform(post("/api/v1/clients/3/emails/drafts/10/send"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(containsString("\"code\":\"MAIL_NOT_CONFIGURED\"")));
    }

    @Test
    void sendDraft_mapsAlreadySentTo409() throws Exception {
        when(emailService.sendDraft(3L, 10L, operator))
                .thenThrow(new ru.quard0r.kcrbackend.common.error.DomainException(
                        ru.quard0r.kcrbackend.common.error.ErrorCode.EMAIL_DRAFT_ALREADY_SENT));

        mockMvc.perform(post("/api/v1/clients/3/emails/drafts/10/send"))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("\"code\":\"EMAIL_DRAFT_ALREADY_SENT\"")));
    }
}
