package com.cloudbase.service;

import com.cloudbase.dto.RuntimeDtos.LogLine;
import com.cloudbase.service.support.TimedLine;

import java.time.Instant;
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
            TimedLine line = TimedLine.parse(text);
            Instant time = line.time() == null ? Instant.now() : line.time();
            lines.add(new LogLine("log-" + (lines.size() + 1), time.toString(), levelOf(line.message()), null, line.message()));
        }
        return lines;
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
