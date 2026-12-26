package com.cloudbase.dto;

import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.Locale;

/**
 * The body of every refused or failed request.
 *
 * @param error   a stable word for programs
 * @param message a sentence for people; the web app shows it as it is
 */
public record ApiError(String timestamp, int status, String error, String message) {

    public static ApiError of(HttpStatus status, String error, String message) {
        return new ApiError(Instant.now().toString(), status.value(), error, message);
    }

    /** Named after the status, for example "not_found". */
    public static ApiError of(HttpStatus status, String message) {
        return of(status, status.name().toLowerCase(Locale.ROOT), message);
    }
}
