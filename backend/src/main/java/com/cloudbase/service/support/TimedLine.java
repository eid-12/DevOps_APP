package com.cloudbase.service.support;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * A log line with its time in front, as Docker writes it: {@code 2026-01-01T12:00:00Z message}. Deploy logs use the
 * same form, so a browser can show every line in the reader's own time zone.
 *
 * @param time null when the line does not start with one
 */
public record TimedLine(Instant time, String message) {

    public static TimedLine parse(String line) {
        int space = line.indexOf(' ');
        try {
            Instant time = Instant.parse(space < 0 ? line : line.substring(0, space));
            return new TimedLine(time, space < 0 ? "" : line.substring(space + 1));
        } catch (DateTimeParseException e) {
            return new TimedLine(null, line);
        }
    }

    @Override
    public String toString() {
        return time == null ? message : time + " " + message;
    }
}
