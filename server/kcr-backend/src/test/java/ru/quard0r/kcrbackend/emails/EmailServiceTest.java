package ru.quard0r.kcrbackend.emails;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.quard0r.kcrbackend.ai.MlServiceClient;
import ru.quard0r.kcrbackend.ai.dto.AiProxyRequest;
import ru.quard0r.kcrbackend.ai.dto.AiProxyResponse;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.emails.dto.EmailDraftCreateRequest;
import ru.quard0r.kcrbackend.emails.dto.EmailDraftResponse;
import ru.quard0r.kcrbackend.emails.dto.EmailExtraResponse;
import ru.quard0r.kcrbackend.emails.dto.EmailTemplatesResponse;
import ru.quard0r.kcrbackend.emails.dto.LetterFillMlRequest;
import ru.quard0r.kcrbackend.emails.dto.LetterFillMlResponse;
import ru.quard0r.kcrbackend.emails.model.EmailDraft;
import ru.quard0r.kcrbackend.emails.model.EmailDraftStatus;
import ru.quard0r.kcrbackend.emails.model.EmailTemplate;
import ru.quard0r.kcrbackend.emails.repository.EmailDraftRepository;
import ru.quard0r.kcrbackend.emails.repository.EmailTemplateRepository;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.repository.DocumentTransferSnapshotRepository;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class EmailServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String REPORTING_PERIOD = "2 кв 2026";

    @Mock
    private EmailTemplateRepository emailTemplateRepository;

    @Mock
    private EmailDraftRepository emailDraftRepository;

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private DocumentTransferSnapshotRepository documentTransferSnapshotRepository;

    @Mock
    private MlServiceClient mlServiceClient;

    @Mock
    private LetterIntegrityValidator letterIntegrityValidator;

    @Mock
    private MailSendingService mailSendingService;

    private EmailService emailService;

    @BeforeEach
    void createEmailService() {
        emailService = new EmailService(
                emailTemplateRepository,
                emailDraftRepository,
                clientRepository,
                documentTransferSnapshotRepository,
                mlServiceClient,
                letterIntegrityValidator,
                mailSendingService,
                jsonMapper(),
                CLOCK);
    }

    private ObjectMapper jsonMapper() {
        return JsonMapper.builder().build();
    }

    private User user(long id, String username, Role role) {
        return User.builder()
                .id(id)
                .username(username)
                .displayName(username + "DisplayName")
                .role(role)
                .build();
    }

    private Client client(User assignee) {
        return client(assignee, "Петров Пётр Петрович", "Иванов Иван");
    }

    private Client client(User assignee, String manager, String contactPerson) {
        return Client.builder()
                .id(3L)
                .kcrCode("ABC12345")
                .organizationName("ООО Ромашка")
                .manager(manager)
                .contactPerson(contactPerson)
                .assignee(assignee)
                .build();
    }

    private EmailTemplate callMissedTemplate() {
        return EmailTemplate.builder()
                .id(2L)
                .code("CALL_MISSED")
                .name("Если не дозвонились")
                .subject("Сертификаты {{organizationName}}, {{kcrCode}}")
                .body(
                        "Добрый день, {{contactFullName}}!!! Я {{operatorName}}. Жду документы {{period}} до {{deadline}}.")
                .build();
    }

    private EmailTemplate callSummaryTemplate() {
        return EmailTemplate.builder()
                .id(3L)
                .code("CALL_SUMMARY")
                .name("После звонка")
                .subject("Сертификаты {{organizationName}}, {{kcrCode}}")
                .body("Добрый день, {{contactFullName}}! Отчёт {{period}}, срок {{deadline}}.")
                .build();
    }

    private EmailDraftCreateRequest callMissedRequest(String recipientEmail) {
        return new EmailDraftCreateRequest("CALL_MISSED", recipientEmail, Map.of());
    }

    private DocumentTransferSnapshot snapshot(Client client, String reportingPeriod) {
        return DocumentTransferSnapshot.builder()
                .id(5L)
                .client(client)
                .reportingPeriod(reportingPeriod)
                .snapshotDate(LocalDate.parse("2026-06-30"))
                .notTransferredDocuments(1)
                .build();
    }

    private void stubSnapshot(Client client) {
        when(documentTransferSnapshotRepository.findTopByClientIdOrderBySnapshotDateDescIdDesc(client.getId()))
                .thenReturn(Optional.of(snapshot(client, REPORTING_PERIOD)));
    }

    private void stubFillFlow(Client client, User actor, EmailTemplate template) {
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailTemplateRepository.findByCode(template.getCode())).thenReturn(Optional.of(template));
        stubSnapshot(client);
        when(mlServiceClient.exchange(any())).thenAnswer(invocation -> {
            LetterFillMlRequest request = jsonMapper()
                    .readValue(((AiProxyRequest) invocation.getArgument(0)).body(), LetterFillMlRequest.class);
            String filled = request.templateBody().replace("{{contactFullName}}", "Пётр Петрович");
            return new AiProxyResponse(
                    200,
                    "application/json",
                    null,
                    jsonMapper().writeValueAsBytes(new LetterFillMlResponse("Заполненная тема", filled)));
        });
        when(letterIntegrityValidator.isIntact(any(), any())).thenReturn(true);
        when(emailDraftRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void listTemplates_exposesOnlyOperatorExtrasPerTemplate() {
        when(emailTemplateRepository.findAll())
                .thenReturn(List.of(
                        EmailTemplate.builder()
                                .id(1L)
                                .code("CALL_MISSED")
                                .name("Если не дозвонились")
                                .subject("Тема")
                                .body("Текст")
                                .build(),
                        EmailTemplate.builder()
                                .id(2L)
                                .code("CALL_SUMMARY")
                                .name("После звонка")
                                .subject("Тема")
                                .body("Текст")
                                .build(),
                        EmailTemplate.builder()
                                .id(3L)
                                .code("MEETING_AGENDA")
                                .name("К встрече")
                                .subject("Тема")
                                .body("Текст")
                                .build()));

        EmailTemplatesResponse response = emailService.listTemplates();

        assertEquals(List.of(), response.templates().get(0).extras());
        assertEquals(
                List.of("deadline"),
                response.templates().get(1).extras().stream()
                        .map(EmailExtraResponse::key)
                        .toList());
        assertEquals(List.of(), response.templates().get(2).extras());
    }

    @Test
    void createDraft_happyPath_buildsFactsAndSavesPendingDraft() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        EmailTemplate template = callMissedTemplate();
        stubFillFlow(client, operator, template);

        EmailDraftResponse response =
                emailService.createDraft(client.getId(), callMissedRequest("client@example.ru"), operator);

        ArgumentCaptor<AiProxyRequest> mlCaptor = ArgumentCaptor.forClass(AiProxyRequest.class);
        verify(mlServiceClient).exchange(mlCaptor.capture());
        AiProxyRequest mlRequest = mlCaptor.getValue();
        assertEquals("POST", mlRequest.method());
        assertEquals("/letters/fill", mlRequest.path());
        assertEquals(7L, mlRequest.callerId());
        assertEquals("OPERATOR", mlRequest.callerRole());
        LetterFillMlRequest sent = jsonMapper().readValue(mlRequest.body(), LetterFillMlRequest.class);
        assertEquals(template.getSubject(), sent.templateSubject());
        assertEquals(template.getBody(), sent.templateBody());
        Map<String, String> facts = sent.facts();
        assertEquals("ООО Ромашка", facts.get("organizationName"));
        assertEquals("ABC12345", facts.get("kcrCode"));
        assertEquals("Пётр Петрович", facts.get("contactFullName"));
        assertEquals("operatorDisplayName", facts.get("operatorName"));
        assertEquals(REPORTING_PERIOD, facts.get("period"));
        assertEquals(expectedAutoDeadline(), facts.get("deadline"));
        assertNull(facts.get("doxiUrl"));
        assertNull(facts.get("instructionUrl"));
        assertNull(facts.get("courierAddress"));
        assertNull(facts.get("postAddress"));

        ArgumentCaptor<EmailDraft> draftCaptor = ArgumentCaptor.forClass(EmailDraft.class);
        verify(emailDraftRepository).save(draftCaptor.capture());
        EmailDraft saved = draftCaptor.getValue();
        assertEquals(EmailDraftStatus.PENDING, saved.getStatus());
        assertEquals(operator, saved.getCreatedBy());
        assertEquals(NOW, saved.getCreatedAt());
        assertEquals("client@example.ru", saved.getRecipientEmail());
        assertNull(saved.getSentAt());

        assertEquals(EmailDraftStatus.PENDING, response.status());
        assertEquals("Если не дозвонились", response.templateName());
        assertEquals(NOW, response.createdAt());
    }

    @Test
    void createDraft_blankManager_parsesContactPerson() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator, "  ", "Иванова Анна Сергеевна");
        EmailTemplate template = callMissedTemplate();
        stubFillFlow(client, operator, template);

        emailService.createDraft(client.getId(), callMissedRequest("client@example.ru"), operator);

        LetterFillMlRequest sent = capturedFacts();
        assertEquals("Анна Сергеевна", sent.facts().get("contactFullName"));
    }

    @Test
    void createDraft_blankManagerAndContactPerson_usesFallbackName() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator, "", "");
        EmailTemplate template = callMissedTemplate();
        stubFillFlow(client, operator, template);

        emailService.createDraft(client.getId(), callMissedRequest("client@example.ru"), operator);

        LetterFillMlRequest sent = capturedFacts();
        assertEquals("коллега", sent.facts().get("contactFullName"));
    }

    @Test
    void createDraft_callSummary_passesManualDeadlineAndIgnoresUnknownExtras() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        EmailTemplate template = callSummaryTemplate();
        stubFillFlow(client, operator, template);

        emailService.createDraft(
                client.getId(),
                new EmailDraftCreateRequest(
                        "CALL_SUMMARY",
                        "client@example.ru",
                        Map.of("deadline", "до 20 декабря 2026 г.", "unknownKey", "x")),
                operator);

        LetterFillMlRequest sent = capturedFacts();
        assertEquals("до 20 декабря 2026 г.", sent.facts().get("deadline"));
        assertFalse(sent.facts().containsKey("unknownKey"));
    }

    @Test
    void createDraft_clientWithoutSnapshots_requiresPeriodBeforeMlCall() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailTemplateRepository.findByCode("CALL_MISSED")).thenReturn(Optional.of(callMissedTemplate()));
        when(documentTransferSnapshotRepository.findTopByClientIdOrderBySnapshotDateDescIdDesc(client.getId()))
                .thenReturn(Optional.empty());

        DomainException exception = assertThrows(
                DomainException.class,
                () -> emailService.createDraft(client.getId(), callMissedRequest("client@example.ru"), operator));

        assertEquals(ErrorCode.EMAIL_EXTRA_REQUIRED, exception.getErrorCode());
        assertEquals("Отчётный период не найден: у клиента нет ни одного среза", exception.getMessage());
        verify(mlServiceClient, never()).exchange(any());
        verify(emailDraftRepository, never()).save(any(EmailDraft.class));
    }

    @Test
    void createDraft_adminAllowedForForeignClient() {
        User admin = user(1L, "admin", Role.ADMIN);
        Client client = client(user(7L, "operator", Role.OPERATOR));
        EmailTemplate template = callMissedTemplate();
        stubFillFlow(client, admin, template);

        EmailDraftResponse response =
                emailService.createDraft(client.getId(), callMissedRequest("client@example.ru"), admin);

        assertEquals(EmailDraftStatus.PENDING, response.status());
        verify(emailDraftRepository).save(any(EmailDraft.class));
    }

    @Test
    void createDraft_forbiddenForOperatorWithoutAssignment() {
        User actor = user(9L, "other", Role.OPERATOR);
        Client client = client(user(7L, "operator", Role.OPERATOR));
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));

        DomainException exception = assertThrows(
                DomainException.class,
                () -> emailService.createDraft(client.getId(), callMissedRequest("client@example.ru"), actor));

        assertEquals(ErrorCode.EMAIL_ACCESS_FORBIDDEN, exception.getErrorCode());
        verify(mlServiceClient, never()).exchange(any());
        verify(emailDraftRepository, never()).save(any(EmailDraft.class));
    }

    @Test
    void createDraft_clientNotFound() {
        when(clientRepository.findById(404L)).thenReturn(Optional.empty());

        DomainException exception = assertThrows(
                DomainException.class,
                () -> emailService.createDraft(
                        404L, callMissedRequest("client@example.ru"), user(7L, "operator", Role.OPERATOR)));

        assertEquals(ErrorCode.CLIENT_NOT_FOUND, exception.getErrorCode());
    }

    @Test
    void createDraft_templateNotFound() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailTemplateRepository.findByCode("CALL_MISSED")).thenReturn(Optional.empty());

        DomainException exception = assertThrows(
                DomainException.class,
                () -> emailService.createDraft(client.getId(), callMissedRequest("client@example.ru"), operator));

        assertEquals(ErrorCode.EMAIL_TEMPLATE_NOT_FOUND, exception.getErrorCode());
    }

    @Test
    void createDraft_rejectsInvalidRecipient() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailTemplateRepository.findByCode("CALL_MISSED")).thenReturn(Optional.of(callMissedTemplate()));

        DomainException exception = assertThrows(
                DomainException.class,
                () -> emailService.createDraft(client.getId(), callMissedRequest("not-an-email"), operator));

        assertEquals(ErrorCode.EMAIL_RECIPIENT_INVALID, exception.getErrorCode());
        verify(mlServiceClient, never()).exchange(any());
        verify(emailDraftRepository, never()).save(any(EmailDraft.class));
    }

    @Test
    void createDraft_rejectsNonAsciiRecipient() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailTemplateRepository.findByCode("CALL_MISSED")).thenReturn(Optional.of(callMissedTemplate()));

        List<String> nonAsciiRecipients = List.of("иван@пример.ру", "test@пример.ру", "иван@mail.ru");
        for (String recipient : nonAsciiRecipients) {
            DomainException exception = assertThrows(
                    DomainException.class,
                    () -> emailService.createDraft(client.getId(), callMissedRequest(recipient), operator));

            assertEquals(ErrorCode.EMAIL_RECIPIENT_INVALID, exception.getErrorCode());
        }
        verify(mlServiceClient, never()).exchange(any());
        verify(emailDraftRepository, never()).save(any(EmailDraft.class));
    }

    @Test
    void createDraft_acceptsAsciiRecipient() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        EmailTemplate template = callMissedTemplate();
        stubFillFlow(client, operator, template);

        List<String> asciiRecipients =
                List.of("user@example.com", "user.name+tag@mail-server.example.com", "USER@EXAMPLE.COM");
        for (String recipient : asciiRecipients) {
            EmailDraftResponse response =
                    emailService.createDraft(client.getId(), callMissedRequest(recipient), operator);

            assertEquals(recipient, response.recipientEmail());
        }
    }

    @Test
    void createDraft_requiresManualExtra_andNamesTheField() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailTemplateRepository.findByCode("CALL_SUMMARY")).thenReturn(Optional.of(callSummaryTemplate()));
        stubSnapshot(client);

        DomainException exception = assertThrows(
                DomainException.class,
                () -> emailService.createDraft(
                        client.getId(),
                        new EmailDraftCreateRequest("CALL_SUMMARY", "client@example.ru", Map.of()),
                        operator));

        assertEquals(ErrorCode.EMAIL_EXTRA_REQUIRED, exception.getErrorCode());
        assertEquals("Required field is missing: Срок передачи документов", exception.getMessage());
        verify(mlServiceClient, never()).exchange(any());
        verify(emailDraftRepository, never()).save(any(EmailDraft.class));
    }

    @Test
    void createDraft_mlUnavailable() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailTemplateRepository.findByCode("CALL_MISSED")).thenReturn(Optional.of(callMissedTemplate()));
        stubSnapshot(client);
        when(mlServiceClient.exchange(any())).thenThrow(new DomainException(ErrorCode.AI_SERVICE_UNAVAILABLE));

        DomainException exception = assertThrows(
                DomainException.class,
                () -> emailService.createDraft(client.getId(), callMissedRequest("client@example.ru"), operator));

        assertEquals(ErrorCode.AI_SERVICE_UNAVAILABLE, exception.getErrorCode());
        verify(emailDraftRepository, never()).save(any(EmailDraft.class));
    }

    @Test
    void createDraft_integrityFailure_leavesDraftUnsaved() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        EmailTemplate template = callMissedTemplate();
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailTemplateRepository.findByCode(template.getCode())).thenReturn(Optional.of(template));
        stubSnapshot(client);
        when(mlServiceClient.exchange(any()))
                .thenReturn(new AiProxyResponse(
                        200,
                        "application/json",
                        null,
                        jsonMapper().writeValueAsBytes(new LetterFillMlResponse("Правки темы !!!", "Правки тела"))));
        when(letterIntegrityValidator.isIntact(any(), any())).thenReturn(false);

        DomainException exception = assertThrows(
                DomainException.class,
                () -> emailService.createDraft(client.getId(), callMissedRequest("client@example.ru"), operator));

        assertEquals(ErrorCode.LETTER_FILL_INVALID, exception.getErrorCode());
        verify(emailDraftRepository, never()).save(any(EmailDraft.class));
    }

    @Test
    void sendDraft_marksSentAndStampsTime() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        EmailDraft draft = draft(client, EmailDraftStatus.PENDING);
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailDraftRepository.findById(10L)).thenReturn(Optional.of(draft));
        when(emailTemplateRepository.findByCode("CALL_MISSED")).thenReturn(Optional.empty());
        when(emailDraftRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        EmailDraftResponse response = emailService.sendDraft(client.getId(), 10L, operator);

        verify(mailSendingService).send("client@example.ru", "Тема письма", "Текст письма");
        assertEquals(EmailDraftStatus.SENT, response.status());
        assertEquals(NOW, response.sentAt());
    }

    @Test
    void sendDraft_rejectsAlreadySentDraft() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailDraftRepository.findById(10L)).thenReturn(Optional.of(draft(client, EmailDraftStatus.SENT)));

        DomainException exception =
                assertThrows(DomainException.class, () -> emailService.sendDraft(client.getId(), 10L, operator));

        assertEquals(ErrorCode.EMAIL_DRAFT_ALREADY_SENT, exception.getErrorCode());
        verify(mailSendingService, never()).send(any(), any(), any());
        verify(emailDraftRepository, never()).save(any(EmailDraft.class));
    }

    @Test
    void sendDraft_draftOfAnotherClient() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        Client otherClient = Client.builder()
                .id(99L)
                .kcrCode("ZZZ99999")
                .organizationName("Другой")
                .build();
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailDraftRepository.findById(10L)).thenReturn(Optional.of(draft(otherClient, EmailDraftStatus.PENDING)));

        DomainException exception =
                assertThrows(DomainException.class, () -> emailService.sendDraft(client.getId(), 10L, operator));

        assertEquals(ErrorCode.EMAIL_DRAFT_NOT_FOUND, exception.getErrorCode());
        verify(mailSendingService, never()).send(any(), any(), any());
    }

    @Test
    void sendDraft_withoutMailConfigured() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        when(emailDraftRepository.findById(10L)).thenReturn(Optional.of(draft(client, EmailDraftStatus.PENDING)));
        org.mockito.Mockito.doThrow(new DomainException(ErrorCode.MAIL_NOT_CONFIGURED))
                .when(mailSendingService)
                .send(any(), any(), any());

        DomainException exception =
                assertThrows(DomainException.class, () -> emailService.sendDraft(client.getId(), 10L, operator));

        assertEquals(ErrorCode.MAIL_NOT_CONFIGURED, exception.getErrorCode());
        verify(emailDraftRepository, never()).save(any(EmailDraft.class));
    }

    @Test
    void listDrafts_returnsNewestFirst_withTemplateNameFallback() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client(operator);
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));
        EmailDraft newest = draft(client, EmailDraftStatus.PENDING);
        EmailDraft older = EmailDraft.builder()
                .id(4L)
                .client(client)
                .templateCode("MEETING_AGENDA")
                .recipientEmail("client@example.ru")
                .subject("Старая тема")
                .body("Старый текст")
                .status(EmailDraftStatus.SENT)
                .createdBy(operator)
                .createdAt(NOW.minusSeconds(60))
                .sentAt(NOW.minusSeconds(30))
                .build();
        when(emailDraftRepository.findTop20ByClientIdOrderByCreatedAtDescIdDesc(client.getId()))
                .thenReturn(List.of(newest, older));
        when(emailTemplateRepository.findByCode("CALL_MISSED")).thenReturn(Optional.empty());
        when(emailTemplateRepository.findByCode("MEETING_AGENDA")).thenReturn(Optional.empty());

        List<EmailDraftResponse> drafts = emailService.listDrafts(client.getId(), operator);

        assertEquals(2, drafts.size());
        assertEquals("CALL_MISSED", drafts.get(0).templateName());
        assertEquals(EmailDraftStatus.PENDING, drafts.get(0).status());
        assertEquals("MEETING_AGENDA", drafts.get(1).templateName());
        assertEquals(NOW.minusSeconds(30), drafts.get(1).sentAt());
    }

    private LetterFillMlRequest capturedFacts() {
        ArgumentCaptor<AiProxyRequest> mlCaptor = ArgumentCaptor.forClass(AiProxyRequest.class);
        verify(mlServiceClient).exchange(mlCaptor.capture());
        return jsonMapper().readValue(mlCaptor.getValue().body(), LetterFillMlRequest.class);
    }

    private static String expectedAutoDeadline() {
        LocalDate composeDate = LocalDate.now(ZoneId.of("Europe/Moscow"));
        return DateTimeFormatter.ofPattern("d MMMM yyyy 'г.'", new Locale("ru")).format(composeDate.plusDays(14));
    }

    private EmailDraft draft(Client client, EmailDraftStatus status) {
        return EmailDraft.builder()
                .id(10L)
                .client(client)
                .templateCode("CALL_MISSED")
                .recipientEmail("client@example.ru")
                .subject("Тема письма")
                .body("Текст письма")
                .status(status)
                .createdBy(user(7L, "operator", Role.OPERATOR))
                .createdAt(NOW)
                .build();
    }
}
