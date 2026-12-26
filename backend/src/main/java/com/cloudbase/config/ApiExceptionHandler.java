package com.cloudbase.config;

import com.cloudbase.github.GitHubOAuthException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Maps domain errors to JSON bodies the Angular client can show.
 * Avoids opaque 500s for expected OAuth failures (expired code, bad secret, …).
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(GitHubOAuthException.class)
    public ResponseEntity<Map<String, Object>> handleGitHubOAuth(GitHubOAuthException ex) {
        if (ex.getStatus().is5xxServerError()) {
            log.warn("GitHub OAuth error [{}]: {}", ex.getErrorCode(), ex.getMessage());
        } else {
            log.info("GitHub OAuth client error [{}]: {}", ex.getErrorCode(), ex.getMessage());
        }
        return ResponseEntity.status(ex.getStatus()).body(errorBody(
                ex.getStatus().value(),
                ex.getErrorCode(),
                ex.getMessage()
        ));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleResponseStatus(ResponseStatusException ex) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String message = ex.getReason() != null ? ex.getReason() : status.getReasonPhrase();
        // Never leak Spring's "404 NOT_FOUND \"…\"" getMessage() form to clients
        if (message != null && message.matches("(?s)^\\d{3}\\s+[A-Z_]+\\s.*")) {
            int q = message.indexOf('"');
            int q2 = message.lastIndexOf('"');
            if (q >= 0 && q2 > q) {
                message = message.substring(q + 1, q2);
            } else {
                message = status.getReasonPhrase();
            }
        }
        return ResponseEntity.status(status).body(errorBody(
                status.value(),
                status.name().toLowerCase(),
                message
        ));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        String details = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> e.getField() + ": " + e.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return ResponseEntity.badRequest().body(errorBody(
                HttpStatus.BAD_REQUEST.value(),
                "validation_error",
                details.isBlank() ? "Validation failed" : details
        ));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String, Object>> handleUnreadableRequest(Exception ex) {
        return ResponseEntity.badRequest().body(errorBody(
                HttpStatus.BAD_REQUEST.value(),
                "bad_request",
                "Malformed request"
        ));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(errorBody(
                HttpStatus.BAD_REQUEST.value(),
                "bad_request",
                clientSafeMessage(ex.getMessage())
        ));
    }

    /**
     * Our validators write messages for users; JDK and library messages name internal classes and packages
     * (e.g. "No enum constant com.cloudbase.model.DatabaseType.X"). Those are replaced with a generic text.
     */
    static String clientSafeMessage(String message) {
        if (message == null || message.isBlank()
                || message.startsWith("No enum constant")
                || message.matches("(?s).*\\b(?:com|org|java|javax|jakarta)\\.[a-z]+\\.[A-Za-z].*")) {
            return "Bad request";
        }
        return message;
    }

    /** The database is down or all its connections are busy: worth a retry, unlike a 500. */
    @ExceptionHandler({DataAccessResourceFailureException.class, TransientDataAccessException.class,
            CannotCreateTransactionException.class})
    public ResponseEntity<Map<String, Object>> handleDatabaseUnavailable(Exception ex) {
        log.error("Database unavailable: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "10").body(errorBody(
                HttpStatus.SERVICE_UNAVAILABLE.value(),
                "service_unavailable",
                "CloudBase is temporarily unavailable. Please try again in a moment."
        ));
    }

    /** Two requests raced for the same unique value; the database let one of them win. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> handleConflict(DataIntegrityViolationException ex) {
        log.warn("Conflicting write refused: {}", ex.getMostSpecificCause().getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(errorBody(
                HttpStatus.CONFLICT.value(),
                "conflict",
                "This was changed by another request at the same time. Reload and try again."
        ));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleGeneric(Exception ex) {
        // Spring MVC's own client errors (unknown route, wrong method, unsupported media type,
        // missing parameter, …) keep their 4xx status instead of becoming an opaque 500.
        if (ex instanceof ErrorResponse er) {
            HttpStatus status = HttpStatus.resolve(er.getStatusCode().value());
            if (status != null && status.is4xxClientError()) {
                return ResponseEntity.status(status).body(errorBody(
                        status.value(),
                        status.name().toLowerCase(),
                        status.getReasonPhrase()
                ));
            }
        }
        log.error("Unhandled error", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorBody(
                HttpStatus.INTERNAL_SERVER_ERROR.value(),
                "internal_error",
                "An unexpected error occurred"
        ));
    }

    private static Map<String, Object> errorBody(int status, String error, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status);
        body.put("error", error);
        body.put("message", message);
        return body;
    }
}
