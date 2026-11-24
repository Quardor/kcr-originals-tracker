package ru.quard0r.kcrbackend.letters;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.quard0r.kcrbackend.letters.dto.LetterSendRequest;
import ru.quard0r.kcrbackend.letters.dto.LetterSendResponse;
import ru.quard0r.kcrbackend.security.CustomUserDetails;

@RestController
@RequestMapping("/api/v1/clients/{id}/letters")
@RequiredArgsConstructor
public class LetterController {

    private final LetterService letterService;

    /** Отправить письмо клиенту (§11.9): только с явным подтверждением сотрудника. */
    @PostMapping("/send")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
    public ResponseEntity<LetterSendResponse> sendLetter(
            @PathVariable Long id,
            @Valid @RequestBody LetterSendRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails)
    {
        return ResponseEntity.ok(letterService.send(id, request, userDetails.user()));
    }
}
