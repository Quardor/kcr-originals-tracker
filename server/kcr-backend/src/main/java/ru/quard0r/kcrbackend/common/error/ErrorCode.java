package ru.quard0r.kcrbackend.common.error;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * Реестр кодов ошибок API: имя константы — машиночитаемый код из ErrorResponse,
 * HTTP-статус и сообщение по умолчанию задаются в одном месте (см. §6 ARCHITECTURE.md).
 */
@Getter
public enum ErrorCode {
    // аутентификация
    AUTHENTICATION_REQUIRED(HttpStatus.UNAUTHORIZED, "Authentication required"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Invalid credentials"),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "Invalid refresh token"),
    USERNAME_ALREADY_TAKEN(HttpStatus.CONFLICT, "Username already taken"),
    EMAIL_ALREADY_TAKEN(HttpStatus.CONFLICT, "Email already taken"),
    TOO_MANY_AUTH_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS,
            "Too many authentication attempts, please try again later"),

    // клиенты
    CLIENT_NOT_FOUND(HttpStatus.NOT_FOUND, "Client not found"),
    CLIENT_ALREADY_EXISTS(HttpStatus.CONFLICT, "Client with this KCR code already exists"),
    BLANK_ORGANIZATION_NAME(HttpStatus.BAD_REQUEST, "Organization name must not be blank"),
    INVALID_SORT_FIELD(HttpStatus.BAD_REQUEST, "Invalid sort field"),
    INVALID_SORT_DIRECTION(HttpStatus.BAD_REQUEST, "Invalid sort direction"),

    // импорт Excel (§11.4)
    IMPORT_FILE_REQUIRED(HttpStatus.BAD_REQUEST, "Import file is required"),
    IMPORT_FILE_UNREADABLE(HttpStatus.BAD_REQUEST, "Unable to read the file as an Excel workbook"),
    IMPORT_PERIOD_NOT_FOUND(HttpStatus.BAD_REQUEST, "No sheet matches the selected reporting period"),

    // операторский цикл (§11.4)
    CLIENT_ALREADY_TAKEN(HttpStatus.CONFLICT, "Client is already taken by another operator"),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "User not found"),
    STAGE_CHANGE_FORBIDDEN(HttpStatus.FORBIDDEN, "Stage change is not allowed for this operator"),
    EVENT_TYPE_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "This event type cannot be created manually"),
    EVENT_FIELD_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "Field is not allowed for this event type"),
    CALL_RESULT_REQUIRED(HttpStatus.BAD_REQUEST, "Call result is required for CALL events"),
    CLAIM_NOT_FOUND(HttpStatus.NOT_FOUND, "Claim not found"),
    SANCTION_NOT_FOUND(HttpStatus.NOT_FOUND, "Sanction not found"),

    // письма (отправка, §11.9)
    LETTER_CONFIRMATION_REQUIRED(HttpStatus.BAD_REQUEST, "Letter sending requires explicit confirmation"),
    LETTER_RECIPIENT_MISSING(HttpStatus.BAD_REQUEST, "Client contact email is missing"),
    LETTER_SEND_FAILED(HttpStatus.BAD_GATEWAY, "Letter could not be sent"),

    // запрос не прошёл разбор/валидацию (ошибки фреймворка, GlobalExceptionHandler)
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Validation failed"),
    MALFORMED_REQUEST_BODY(HttpStatus.BAD_REQUEST, "Malformed request body"),
    INVALID_REQUEST_PARAMETER(HttpStatus.BAD_REQUEST, "Invalid request parameter"),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "Resource not found"),
    DATA_CONFLICT(HttpStatus.CONFLICT, "Data integrity violation"),

    // внутренние
    SHA256_UNAVAILABLE(HttpStatus.INTERNAL_SERVER_ERROR, "SHA-256 digest is not available in the JRE"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error");

    private final HttpStatus httpStatus;
    private final String message;

    ErrorCode(HttpStatus httpStatus, String message) {
        this.httpStatus = httpStatus;
        this.message = message;
    }
}
