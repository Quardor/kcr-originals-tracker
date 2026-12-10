package ru.quard0r.kcrbackend.common.error;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.sql.SQLException;
import java.util.List;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void domainExceptionMapsToCodeMessageAndStatus() {
        ResponseEntity<ErrorResponse> response =
                handler.exceptionHandler(new DomainException(ErrorCode.CLIENT_NOT_FOUND));

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals("CLIENT_NOT_FOUND", response.getBody().code());
        assertEquals("Client not found", response.getBody().message());
        assertNotNull(response.getBody().timestamp());
    }

    @Test
    void integrityViolationMapsKnownUniqueConstraintsToSpecificCodes() {
        assertEquals(
                "USERNAME_ALREADY_TAKEN",
                handleIntegrityViolation("uk_users_username").code());
        assertEquals(
                "EMAIL_ALREADY_TAKEN",
                handleIntegrityViolation("uk_users_email").code());
        assertEquals(
                "CLIENT_ALREADY_EXISTS",
                handleIntegrityViolation("uk_clients_kcr_code").code());
    }

    @Test
    void integrityViolationMapsCaseInsensitiveUniqueIndexesToSpecificCodes() {
        assertEquals(
                "USERNAME_ALREADY_TAKEN",
                handleIntegrityViolation("idx_users_username_lower").code());
        assertEquals(
                "EMAIL_ALREADY_TAKEN",
                handleIntegrityViolation("idx_users_email_lower").code());
    }

    @Test
    void integrityViolationMapsKnownConstraintsToConflictStatus() {
        ResponseEntity<ErrorResponse> response = handler.exceptionHandler(integrityViolation("uk_users_username"));

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
    }

    @Test
    void integrityViolationWithUnknownConstraintFallsBackToDataConflict() {
        ResponseEntity<ErrorResponse> response = handler.exceptionHandler(integrityViolation("clients_stage_check"));

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("DATA_CONFLICT", response.getBody().code());
    }

    @Test
    void integrityViolationWithoutConstraintNameFallsBackToDataConflict() {
        DataIntegrityViolationException e =
                new DataIntegrityViolationException("insert failed", new SQLException("boom"));

        ResponseEntity<ErrorResponse> response = handler.exceptionHandler(e);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("DATA_CONFLICT", response.getBody().code());
    }

    @Test
    void integrityViolationParsesConstraintNameFromDriverMessage() {
        SQLException driver =
                new SQLException("ERROR: duplicate key value violates unique constraint \"idx_users_username_lower\"");
        DataIntegrityViolationException e = new DataIntegrityViolationException("insert failed", driver);

        ResponseEntity<ErrorResponse> response = handler.exceptionHandler(e);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("USERNAME_ALREADY_TAKEN", response.getBody().code());
    }

    @Test
    void catchAllMapsUnexpectedExceptionToNeutralInternalError() {
        ResponseEntity<ErrorResponse> response =
                handler.exceptionHandler(new IllegalStateException("boom with details"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals("INTERNAL_ERROR", response.getBody().code());
        assertEquals("Internal server error", response.getBody().message());
    }

    @Test
    void accessDeniedMapsToForbiddenWithAccessDeniedCode() {
        ResponseEntity<ErrorResponse> response = handler.exceptionHandler(new AccessDeniedException("denied"));

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertEquals("ACCESS_DENIED", response.getBody().code());
        assertEquals("Access denied", response.getBody().message());
    }

    @Test
    void methodNotSupportedMapsToMethodNotAllowed() {
        ResponseEntity<ErrorResponse> response =
                handler.exceptionHandler(new HttpRequestMethodNotSupportedException("PUT"));

        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, response.getStatusCode());
        assertEquals("METHOD_NOT_ALLOWED", response.getBody().code());
        assertEquals(
                "HTTP method is not allowed for this endpoint",
                response.getBody().message());
    }

    @Test
    void unsupportedMediaTypeMapsToUnsupportedMediaType() {
        ResponseEntity<ErrorResponse> response = handler.exceptionHandler(
                new HttpMediaTypeNotSupportedException(MediaType.TEXT_PLAIN, List.of(MediaType.MULTIPART_FORM_DATA)));

        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, response.getStatusCode());
        assertEquals("UNSUPPORTED_MEDIA_TYPE", response.getBody().code());
    }

    @Test
    void missingFilePartMapsToImportFileRequired() {
        ResponseEntity<ErrorResponse> response =
                handler.exceptionHandler(new MissingServletRequestPartException("file"));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("IMPORT_FILE_REQUIRED", response.getBody().code());
        assertEquals("Import file is required", response.getBody().message());
    }

    @Test
    void missingNonFilePartMapsToValidationFailed() {
        ResponseEntity<ErrorResponse> response =
                handler.exceptionHandler(new MissingServletRequestPartException("snapshotDate"));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("VALIDATION_FAILED", response.getBody().code());
        assertEquals("Missing request part: snapshotDate", response.getBody().message());
    }

    @Test
    void domainExceptionIsNotCaughtByCatchAll() {
        ResponseEntity<ErrorResponse> response =
                assertDoesNotThrow(() -> handler.exceptionHandler(new DomainException(ErrorCode.INVALID_CREDENTIALS)));

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertEquals("INVALID_CREDENTIALS", response.getBody().code());
    }

    @Test
    void maxUploadSizeExceededMapsToValidationFailed() {
        ResponseEntity<ErrorResponse> response = handler.exceptionHandler(new MaxUploadSizeExceededException(10485760));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("VALIDATION_FAILED", response.getBody().code());
    }

    @Test
    void multipartExpectedMapsToUnsupportedMediaType() {
        ResponseEntity<ErrorResponse> response =
                handler.exceptionHandler(new MultipartException("Current request is not a multipart request"));

        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, response.getStatusCode());
        assertEquals("UNSUPPORTED_MEDIA_TYPE", response.getBody().code());
    }

    @Test
    void multipartFailureCausedByIoErrorMapsToInternalError() {
        ResponseEntity<ErrorResponse> response = handler.exceptionHandler(
                new MultipartException("Failed to parse multipart servlet request", new IOException("boom")));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals("INTERNAL_ERROR", response.getBody().code());
    }

    private DataIntegrityViolationException integrityViolation(String constraintName) {
        SQLException driver =
                new SQLException("ERROR: duplicate key value violates unique constraint \"" + constraintName + "\"");
        ConstraintViolationException hibernate =
                new ConstraintViolationException("could not execute statement", driver, constraintName);
        return new DataIntegrityViolationException("insert failed", hibernate);
    }

    private ErrorResponse handleIntegrityViolation(String constraintName) {
        return handler.exceptionHandler(integrityViolation(constraintName)).getBody();
    }
}
