package com.cloudbase.service.support;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TimedLineTest {

    @Test
    void theTimeInFrontIsReadAndWrittenBack() {
        String line = "2026-01-01T12:00:00Z [Queued] Deploy queued";
        assertEquals(new TimedLine(Instant.parse("2026-01-01T12:00:00Z"), "[Queued] Deploy queued"), TimedLine.parse(line));
        assertEquals(line, TimedLine.parse(line).toString());
        assertEquals("", TimedLine.parse("2026-01-01T12:00:00Z").message());
    }

    @Test
    void aLineWithoutATimeIsKeptWhole() {
        for (String line : new String[]{"[12:00:00] [Queued] written by an earlier release", "listening on 8080", ""}) {
            assertEquals(new TimedLine(null, line), TimedLine.parse(line));
        }
    }
}
