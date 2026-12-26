package com.cloudbase.portainer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reading what Docker sends: framed output, usage counters, and answers with parts missing. */
class DockerAnswersTest {

    private final ObjectMapper json = new ObjectMapper();

    private static byte[] framed(String... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String part : parts) {
            byte[] text = part.getBytes(StandardCharsets.UTF_8);
            out.writeBytes(ByteBuffer.allocate(8).put((byte) 1).position(4).putInt(text.length).array());
            out.writeBytes(text);
        }
        return out.toByteArray();
    }

    @Test
    void framesAreJoinedWithoutTheirHeaders() {
        assertEquals("first\nمرحبا\n", DockerStream.decode(framed("first\n", "مرحبا\n")));
    }

    @Test
    void plainTextAndNothingAreAcceptedAsTheyAre() {
        assertEquals("just text", DockerStream.decode("just text".getBytes(StandardCharsets.UTF_8)));
        assertEquals("", DockerStream.decode(new byte[0]));
        assertEquals("", DockerStream.decode(null));
    }

    @Test
    void aFrameSizeBeyondTheDataIsNotRead() {
        byte[] lying = ByteBuffer.allocate(10).put((byte) 1).position(4).putInt(Integer.MAX_VALUE).array();
        assertFalse(DockerStream.decode(lying).contains("\u0000"));
    }

    @Test
    void usageIsMeasuredAgainstTheReadingBefore() throws JsonProcessingException {
        ContainerStats stats = json.readValue("""
                {"cpu_stats":{"cpu_usage":{"total_usage":300},"system_cpu_usage":2000,"online_cpus":2},
                 "precpu_stats":{"cpu_usage":{"total_usage":100},"system_cpu_usage":1000},
                 "memory_stats":{"usage":134217728,"limit":536870912},"name":"/cb-svc"}""", ContainerStats.class);
        assertEquals(40, stats.cpuPercent(), 0.001);
        assertEquals(128, stats.memoryUsageMb(), 0.001);
        assertEquals(25, stats.memoryPercent(), 0.001);
    }

    @Test
    void aStoppedContainersEmptyStatsAreZero() throws JsonProcessingException {
        ContainerStats stats = json.readValue("{\"cpu_stats\":{},\"precpu_stats\":{},\"memory_stats\":{}}", ContainerStats.class);
        assertEquals(0, stats.cpuPercent());
        assertEquals(0, stats.memoryPercent());
    }

    @Test
    void anAnswerWithoutItsPartsNeverLooksRunning() throws JsonProcessingException {
        ContainerDetails details = json.readValue("{\"Id\":\"x\"}", ContainerDetails.class);
        assertFalse(details.isRunning());
        assertNull(details.label("any"));
        assertNull(details.addressOn("any"));
        assertTrue(details.mounts().isEmpty());
    }
}
