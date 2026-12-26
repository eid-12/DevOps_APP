package com.cloudbase.service;

import com.cloudbase.dto.RuntimeDtos.LogLine;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Turns Docker's log text into lines with a time and a level. */
final class ContainerLogParser {

    private ContainerLogParser() {
    }

    static List<LogLine> parse(String raw) {
        List<LogLine> lines = new ArrayList<>();
        if (raw == null) {
            return lines;
        }
        for (String text : raw.split("\\R")) {
            if (text.isEmpty()) {
                continue;
            }
            // Docker puts the time it received the line in front: 2026-01-01T12:00:00.000000000Z message
            int space = text.indexOf(' ');
            String time = space > 0 ? text.substring(0, space) : text;
            boolean timed = isTime(time);
            String message = !timed ? text : space > 0 ? text.substring(space + 1) : "";
            lines.add(new LogLine("log-" + (lines.size() + 1), timed ? time : Instant.now().toString(), levelOf(message),
                    null, message));
        }
        return lines;
    }

    private static boolean isTime(String text) {
        try {
            Instant.parse(text);
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    /** A guess from the words in it: programs print errors in every possible format. */
    private static String levelOf(String message) {
        String lower = message.toLowerCase(Locale.ROOT);
        if (lower.contains("error") || lower.contains("exception") || lower.contains("fatal")) {
            return "error";
        }
        if (lower.contains("warn")) {
            return "warn";
        }
        return lower.contains("debug") ? "debug" : "info";
    }
}
