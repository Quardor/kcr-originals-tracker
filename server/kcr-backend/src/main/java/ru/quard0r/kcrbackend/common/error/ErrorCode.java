package ru.quard0r.kcrbackend.common.error;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ErrorCode {
    AUTHENTICATION_REQUIRED(HttpStatus.UNAUTHORIZED, "Authentication required"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Invalid credentials"),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "Invalid refresh token"),
    USERNAME_ALREADY_TAKEN(HttpStatus.CONFLICT, "Username already taken"),
    EMAIL_ALREADY_TAKEN(HttpStatus.CONFLICT, "Email already taken"),
    TOO_MANY_AUTH_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS,
            "Too many authentication attempts, please try again later"),

    CLIENT_NOT_FOUND(HttpStatus.NOT_FOUND, "Client not found"),
    CLIENT_ALREADY_EXISTS(HttpStatus.CONFLICT, "Client with this KCR code already exists"),
    BLANK_ORGANIZATION_NAME(HttpStatus.BAD_REQUEST, "Organization name must not be blank"),
    WORK_START_DATE_CHANGE_FORBIDDEN(HttpStatus.FORBIDDEN, "Work start date can only be changed by an administrator"),
    INVALID_SORT_FIELD(HttpStatus.BAD_REQUEST, "Invalid sort field"),
    INVALID_SORT_DIRECTION(HttpStatus.BAD_REQUEST, "Invalid sort direction"),

    IMPORT_FILE_REQUIRED(HttpStatus.BAD_REQUEST, "Import file is required"),
    IMPORT_FILE_UNREADABLE(HttpStatus.BAD_REQUEST, "Unable to read the file as an Excel workbook"),
    IMPORT_SINGLE_SHEET_REQUIRED(HttpStatus.BAD_REQUEST, "Snapshot import file must contain exactly one sheet"),
    IMPORT_SESSION_NOT_FOUND(HttpStatus.NOT_FOUND, "Import session not found"),
    IMPORT_SESSION_ALREADY_APPLIED(HttpStatus.CONFLICT, "Import session is already applied"),
    IMPORT_SESSION_REJECTED(HttpStatus.CONFLICT, "Import session is rejected"),
    IMPORT_SESSION_STALE(HttpStatus.CONFLICT, "Import session is stale: the data changed since the preview"),
    IMPORT_ROW_NOT_FOUND(HttpStatus.NOT_FOUND, "Import row not found in the session"),
    IMPORT_ROW_NOT_EDITABLE(HttpStatus.CONFLICT, "Import row cannot be edited in this session"),
    IMPORT_ROW_KCR_CODE_DUPLICATE(HttpStatus.CONFLICT, "KCR code is already used by another row of this session"),
    IMPORT_ROW_COUNTS_INVALID(HttpStatus.BAD_REQUEST, "Not transferred documents must not exceed total documents"),

    CLIENT_ALREADY_TAKEN(HttpStatus.CONFLICT, "Client is already taken by another operator"),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "User not found"),
    STAGE_CHANGE_FORBIDDEN(HttpStatus.FORBIDDEN, "Stage change is not allowed for this operator"),
    EVENT_TYPE_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "This event type cannot be created manually"),
    EVENT_FIELD_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "Field is not allowed for this event type"),
    CALL_RESULT_REQUIRED(HttpStatus.BAD_REQUEST, "Call result is required for CALL events"),
    CLAIM_NOT_FOUND(HttpStatus.NOT_FOUND, "Claim not found"),
    SANCTION_NOT_FOUND(HttpStatus.NOT_FOUND, "Sanction not found"),

    EMAIL_ACCESS_FORBIDDEN(HttpStatus.FORBIDDEN, "Email letters are not allowed for this operator"),
    EMAIL_TEMPLATE_NOT_FOUND(HttpStatus.NOT_FOUND, "Email template not found"),
    EMAIL_RECIPIENT_INVALID(HttpStatus.BAD_REQUEST, "Recipient email is invalid"),
    EMAIL_EXTRA_REQUIRED(HttpStatus.BAD_REQUEST, "Required email extra is missing"),
    EMAIL_DRAFT_NOT_FOUND(HttpStatus.NOT_FOUND, "Email draft not found"),
    EMAIL_DRAFT_ALREADY_SENT(HttpStatus.CONFLICT, "Email draft is already sent"),
    MAIL_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "SMTP is not configured"),
    LETTER_FILL_INVALID(HttpStatus.BAD_GATEWAY, "AI filled letter does not match the template"),

    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Validation failed"),
    MALFORMED_REQUEST_BODY(HttpStatus.BAD_REQUEST, "Malformed request body"),
    INVALID_REQUEST_PARAMETER(HttpStatus.BAD_REQUEST, "Invalid request parameter"),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "Resource not found"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "HTTP method is not allowed for this endpoint"),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type"),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "Access denied"),
    DATA_CONFLICT(HttpStatus.CONFLICT, "Data integrity violation"),

    AI_SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "AI service is unavailable"),
    SHA256_UNAVAILABLE(HttpStatus.INTERNAL_SERVER_ERROR, "SHA-256 digest is not available in the JRE"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error");

    private final HttpStatus httpStatus;
    private final String message;

    ErrorCode(HttpStatus httpStatus, String message) {
        this.httpStatus = httpStatus;
        this.message = message;
    }
}
