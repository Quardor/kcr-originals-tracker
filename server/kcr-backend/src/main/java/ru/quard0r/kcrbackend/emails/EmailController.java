package ru.quard0r.kcrbackend.emails;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.quard0r.kcrbackend.emails.dto.EmailDraftCreateRequest;
import ru.quard0r.kcrbackend.emails.dto.EmailDraftResponse;
import ru.quard0r.kcrbackend.emails.dto.EmailTemplatesResponse;
import ru.quard0r.kcrbackend.security.CustomUserDetails;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class EmailController
{

    private final EmailService emailService;

    @GetMapping("/email-templates")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
    public ResponseEntity<EmailTemplatesResponse> findTemplates()
    {
        return ResponseEntity.ok(emailService.listTemplates());
    }

    @PostMapping("/clients/{clientId}/emails/drafts")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
    public ResponseEntity<EmailDraftResponse> createDraft(
            @PathVariable Long clientId,
            @Valid @RequestBody EmailDraftCreateRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails)
    {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(emailService.createDraft(clientId, request, userDetails.user()));
    }

    @GetMapping("/clients/{clientId}/emails/drafts")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
    public ResponseEntity<List<EmailDraftResponse>> findDrafts(
            @PathVariable Long clientId,
            @AuthenticationPrincipal CustomUserDetails userDetails)
    {
        return ResponseEntity.ok(emailService.listDrafts(clientId, userDetails.user()));
    }

    @PostMapping("/clients/{clientId}/emails/drafts/{draftId}/send")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
    public ResponseEntity<EmailDraftResponse> sendDraft(
            @PathVariable Long clientId,
            @PathVariable Long draftId,
            @AuthenticationPrincipal CustomUserDetails userDetails)
    {
        return ResponseEntity.ok(emailService.sendDraft(clientId, draftId, userDetails.user()));
    }
}
