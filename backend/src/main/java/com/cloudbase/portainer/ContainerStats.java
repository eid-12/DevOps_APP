package com.cloudbase.portainer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** One reading of Docker's stats, with the CPU counters of the reading before it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ContainerStats(
        @JsonProperty("cpu_stats") Cpu cpu,
        @JsonProperty("precpu_stats") Cpu previousCpu,
        @JsonProperty("memory_stats") Memory memory
) {
    private static final double MB = 1024.0 * 1024.0;

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Cpu(
            @JsonProperty("cpu_usage") Usage usage,
            @JsonProperty("system_cpu_usage") long system,
            @JsonProperty("online_cpus") int online
    ) {
        long total() {
            return usage == null ? 0 : usage.total();
        }

        int cores() {
            if (online > 0) {
                return online;
            }
            return usage == null || usage.perCore() == null ? 0 : usage.perCore().size();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Usage(
            @JsonProperty("total_usage") long total,
            @JsonProperty("percpu_usage") List<Long> perCore
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Memory(@JsonProperty("usage") long usage, @JsonProperty("limit") long limit) {
    }

    /** Share of one core, so two busy cores are 200. */
    public double cpuPercent() {
        if (cpu == null || previousCpu == null) {
            return 0;
        }
        long used = cpu.total() - previousCpu.total();
        long elapsed = cpu.system() - previousCpu.system();
        return elapsed <= 0 || used < 0 ? 0 : (double) used / elapsed * cpu.cores() * 100;
    }

    public double memoryUsageMb() {
        return memory == null ? 0 : memory.usage() / MB;
    }

    public double memoryLimitMb() {
        return memory == null ? 0 : memory.limit() / MB;
    }

    public double memoryPercent() {
        return memory == null || memory.limit() <= 0 ? 0 : memory.usage() * 100.0 / memory.limit();
    }
}
