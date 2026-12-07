package ru.quard0r.kcrbackend.emails;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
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
import ru.quard0r.kcrbackend.emails.dto.EmailTemplateResponse;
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
import ru.quard0r.kcrbackend.users.model.User;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class EmailService
{

    private static final String CALL_MISSED = "CALL_MISSED";
    private static final String CALL_SUMMARY = "CALL_SUMMARY";
    private static final String MEETING_AGENDA = "MEETING_AGENDA";
    private static final String LETTER_FILL_PATH = "/letters/fill";
    private static final String FALLBACK_CONTACT_NAME = "коллега";
    private static final int DEADLINE_OFFSET_DAYS = 14;
    private static final Pattern RECIPIENT_PATTERN = Pattern.compile("^[\\x21-\\x7E]+@[\\x21-\\x7E]+\\.[\\x21-\\x7E]+$");
    private static final DateTimeFormatter DEADLINE_FORMATTER =
            DateTimeFormatter.ofPattern("d MMMM yyyy 'г.'", new Locale("ru"));

    private static final EmailExtraResponse DEADLINE = new EmailExtraResponse("deadline", "Срок передачи документов", true);

    private static final Map<String, List<EmailExtraResponse>> EXTRA_FIELDS_BY_TEMPLATE = Map.of(
            CALL_MISSED, List.of(),
            CALL_SUMMARY, List.of(DEADLINE),
            MEETING_AGENDA, List.of());

    private final EmailTemplateRepository emailTemplateRepository;
    private final EmailDraftRepository emailDraftRepository;
    private final ClientRepository clientRepository;
    private final DocumentTransferSnapshotRepository documentTransferSnapshotRepository;
    private final MlServiceClient mlServiceClient;
    private final LetterIntegrityValidator letterIntegrityValidator;
    private final MailSendingService mailSendingService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Transactional(readOnly = true)
    public EmailTemplatesResponse listTemplates()
    {
        List<EmailTemplateResponse> templates = emailTemplateRepository.findAll().stream()
                .sorted(Comparator.comparing(EmailTemplate::getId))
                .map(template -> EmailTemplateResponse.from(template, extraFields(template.getCode())))
                .toList();
        return new EmailTemplatesResponse(templates);
    }

    @Transactional
    public EmailDraftResponse createDraft(Long clientId, EmailDraftCreateRequest request, User actor)
    {
        Client client = findClient(clientId);
        EmailAccessPolicy.assertAccessAllowed(actor, client);
        EmailTemplate template = emailTemplateRepository.findByCode(request.templateCode())
                .orElseThrow(() -> new DomainException(ErrorCode.EMAIL_TEMPLATE_NOT_FOUND));
        assertRecipientValid(request.recipientEmail());
        Map<String, String> facts = buildFacts(client, actor, template.getCode(), request.extras());
        LetterFillMlResponse filled = fillLetter(template, facts, actor);
        assertIntegrity(template, filled);

        EmailDraft draft = EmailDraft.builder()
                .client(client)
                .templateCode(template.getCode())
                .recipientEmail(request.recipientEmail())
                .subject(filled.subject())
                .body(filled.body())
                .status(EmailDraftStatus.PENDING)
                .createdBy(actor)
                .createdAt(Instant.now(clock))
                .build();
        EmailDraft saved = emailDraftRepository.save(draft);
        return EmailDraftResponse.from(saved, template.getName());
    }

    @Transactional(readOnly = true)
    public List<EmailDraftResponse> listDrafts(Long clientId, User actor)
    {
        Client client = findClient(clientId);
        EmailAccessPolicy.assertAccessAllowed(actor, client);
        return emailDraftRepository.findTop20ByClientIdOrderByCreatedAtDescIdDesc(clientId).stream()
                .map(draft -> EmailDraftResponse.from(draft, templateName(draft.getTemplateCode())))
                .toList();
    }

    @Transactional
    public EmailDraftResponse sendDraft(Long clientId, Long draftId, User actor)
    {
        Client client = findClient(clientId);
        EmailAccessPolicy.assertAccessAllowed(actor, client);
        EmailDraft draft = emailDraftRepository.findById(draftId)
                .orElseThrow(() -> new DomainException(ErrorCode.EMAIL_DRAFT_NOT_FOUND));
        if (!draft.getClient().getId().equals(clientId))
        {
            throw new DomainException(ErrorCode.EMAIL_DRAFT_NOT_FOUND);
        }
        if (draft.getStatus() != EmailDraftStatus.PENDING)
        {
            throw new DomainException(ErrorCode.EMAIL_DRAFT_ALREADY_SENT);
        }
        mailSendingService.send(draft.getRecipientEmail(), draft.getSubject(), draft.getBody());
        draft.setStatus(EmailDraftStatus.SENT);
        draft.setSentAt(Instant.now(clock));
        EmailDraft saved = emailDraftRepository.save(draft);
        return EmailDraftResponse.from(saved, templateName(draft.getTemplateCode()));
    }

    private Client findClient(Long clientId)
    {
        return clientRepository.findById(clientId)
                .orElseThrow(() -> new DomainException(ErrorCode.CLIENT_NOT_FOUND));
    }

    private List<EmailExtraResponse> extraFields(String templateCode)
    {
        return EXTRA_FIELDS_BY_TEMPLATE.getOrDefault(templateCode, List.of());
    }

    private String templateName(String templateCode)
    {
        return emailTemplateRepository.findByCode(templateCode)
                .map(EmailTemplate::getName)
                .orElse(templateCode);
    }

    private static void assertRecipientValid(String recipientEmail)
    {
        if (recipientEmail == null || !RECIPIENT_PATTERN.matcher(recipientEmail).matches())
        {
            throw new DomainException(ErrorCode.EMAIL_RECIPIENT_INVALID);
        }
    }

    private Map<String, String> buildFacts(Client client, User actor, String templateCode,
                                           Map<String, String> extras)
    {
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("organizationName", client.getOrganizationName());
        facts.put("kcrCode", client.getKcrCode());
        facts.put("contactFullName", contactFullName(client));
        facts.put("operatorName", fallbackIfBlank(actor.getDisplayName(), actor.getUsername()));
        facts.put("period", reportingPeriod(client));
        for (EmailExtraResponse field : extraFields(templateCode))
        {
            String value = extras == null ? null : extras.get(field.key());
            if (value == null || value.isBlank())
            {
                throw new DomainException(ErrorCode.EMAIL_EXTRA_REQUIRED,
                        "Required field is missing: " + field.label());
            }
            facts.put(field.key(), value.trim());
        }
        if (CALL_MISSED.equals(templateCode))
        {
            facts.put("deadline", DEADLINE_FORMATTER.format(
                    composeDate().plusDays(DEADLINE_OFFSET_DAYS)));
        }
        return facts;
    }

    private static String contactFullName(Client client)
    {
        String fromManager = ManagerName.firstAndPatronymic(client.getManager());
        if (fromManager != null)
        {
            return fromManager;
        }
        String fromContactPerson = ManagerName.firstAndPatronymic(client.getContactPerson());
        return fromContactPerson != null ? fromContactPerson : FALLBACK_CONTACT_NAME;
    }

    private String reportingPeriod(Client client)
    {
        return documentTransferSnapshotRepository
                .findTopByClientIdOrderBySnapshotDateDescIdDesc(client.getId())
                .map(DocumentTransferSnapshot::getReportingPeriod)
                .map(String::trim)
                .orElseThrow(() -> new DomainException(ErrorCode.EMAIL_EXTRA_REQUIRED,
                        "Отчётный период не найден: у клиента нет ни одного среза"));
    }

    private static LocalDate composeDate()
    {
        return LocalDate.now(ZoneId.of("Europe/Moscow"));
    }

    private static String fallbackIfBlank(String value, String fallback)
    {
        return value == null || value.isBlank() ? fallback : value;
    }

    private LetterFillMlResponse fillLetter(EmailTemplate template, Map<String, String> facts, User actor)
    {
        try
        {
            byte[] payload = objectMapper.writeValueAsBytes(
                    new LetterFillMlRequest(template.getSubject(), template.getBody(), facts));
            AiProxyResponse response = mlServiceClient.exchange(new AiProxyRequest(
                    "POST", LETTER_FILL_PATH, new LinkedMultiValueMap<>(),
                    MediaType.APPLICATION_JSON_VALUE, payload, actor.getId(), actor.getRole().name(), ""));
            if (response.status() != HttpStatus.OK.value())
            {
                throw new DomainException(ErrorCode.AI_SERVICE_UNAVAILABLE);
            }
            return objectMapper.readValue(response.body(), LetterFillMlResponse.class);
        }
        catch (JacksonException e)
        {
            throw new DomainException(ErrorCode.AI_SERVICE_UNAVAILABLE);
        }
    }

    private void assertIntegrity(EmailTemplate template, LetterFillMlResponse filled)
    {
        boolean subjectIntact = letterIntegrityValidator.isIntact(template.getSubject(), filled.subject());
        boolean bodyIntact = letterIntegrityValidator.isIntact(template.getBody(), filled.body());
        if (!subjectIntact || !bodyIntact)
        {
            throw new DomainException(ErrorCode.LETTER_FILL_INVALID);
        }
    }
}
