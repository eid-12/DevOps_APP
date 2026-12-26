package com.cloudbase.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** What a running service shows its owner. */
public final class RuntimeDtos {

    private RuntimeDtos() {
    }

    /** @param stream "deploy" for a deploy's own log, "system" for CloudBase's remarks, absent for the app's output */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LogLine(String id, String timestamp, String level, String stream, String message) {
    }

    public record ExecResponse(List<String> output) {
    }

    /** What the container uses now. */
    public record ResourceUsage(double cpuPercent, double memoryUsageMb, double memoryLimitMb, double memoryPercent) {
    }

    /** The usage at one moment, for the charts; {@code t} is in epoch milliseconds. */
    public record MetricPoint(long t, double cpuPercent, double memoryUsageMb, double memoryLimitMb, double memoryPercent) {
    }

    /** The numbers are absent, not zero, while the service does not run. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MetricsResponse(
            String serviceId,
            boolean available,
            Double cpuPercent,
            Double memoryUsageMb,
            Double memoryLimitMb,
            Double memoryPercent,
            String range,
            List<MetricPoint> history
    ) {
        public static MetricsResponse of(String serviceId, ResourceUsage now, String range, List<MetricPoint> history) {
            return now == null
                    ? new MetricsResponse(serviceId, false, null, null, null, null, range, history)
                    : new MetricsResponse(serviceId, true, now.cpuPercent(), now.memoryUsageMb(), now.memoryLimitMb(),
                            now.memoryPercent(), range, history);
        }
    }

    /**
     * How an app in the same project connects to a database.
     *
     * @param url         the standard form most apps read (Node, Python, Go, PHP)
     * @param jdbcUrl     the form Java reads; absent for engines without one
     * @param appVariable a line to paste into an app's variables: it refers to the password instead of copying it
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DatabaseConnection(
            String dbType,
            String host,
            String port,
            String database,
            String username,
            String password,
            String url,
            String jdbcUrl,
            String appVariable
    ) {
    }
}
